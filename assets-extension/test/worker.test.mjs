import {test} from 'node:test';
import assert from 'node:assert/strict';

const ADDRESS = 'https://www.twitch.tv/moderator/example';

let browser;
let connection;
let sent;
let imports = 0;

/**
 * Starts the worker in a browser with the given tabs, already connected to
 * Chatty.
 */
async function start(t, tabs, read) {
    t.mock.timers.enable({apis: ['setTimeout', 'setInterval', 'Date'], now: Date.parse('2026-12-30T02:00:00Z')});
    sent = [];
    browser = {tabs, created: [], reloaded: [], listeners: {}};
    const event = name => ({addListener: listener => browser.listeners[name] = listener});
    globalThis.chrome = {
        storage: {
            local: {get: async () => ({code: 'example'})},
            session: {get: async () => ({}), set: async () => {}},
            onChanged: event('storage')
        },
        tabs: {
            query: async () => browser.tabs,
            create: async ({url}) => browser.created.push(url),
            reload: async id => browser.reloaded.push(id),
            update: async () => {},
            onRemoved: event('removed'),
            onUpdated: event('updated')
        },
        scripting: {executeScript: script => read(script.target.tabId, script)},
        action: {onClicked: event('clicked')},
        alarms: {create: () => {}, onAlarm: event('alarm')}
    };
    globalThis.WebSocket = class {
        static OPEN = 1;
        readyState = 1;
        constructor() {
            connection = this;
        }
        send(text) {
            sent.push(JSON.parse(text));
        }
        close() {}
    };
    // A different address each time, so that every test has its own worker
    await import('../worker.js?' + imports++);
    await settle();
    receive({type: 'welcome'});
    await settle();
}

const settle = () => new Promise(resolve => setImmediate(resolve));
const receive = message => connection.onmessage({data: JSON.stringify(message)});

async function open() {
    receive({type: 'open', channel: 'example'});
    await settle();
}

const never = () => new Promise(() => {});
const answer = async () => [{result: {page: 1, access: true, loaded: null, update: null}}];
const tab = (id, more) => ({id, url: ADDRESS, discarded: false, autoDiscardable: false, ...more});

test('open_noTab_createsOne', async t => {
    await start(t, [], answer);
    await open();
    assert.deepEqual(browser.created, [ADDRESS]);
});

test('open_tabAnswers_leavesItAlone', async t => {
    await start(t, [tab(1)], answer);
    t.mock.timers.tick(5000);
    await settle();
    await open();
    assert.deepEqual([browser.created, browser.reloaded], [[], []]);
});

test('open_tabUnloaded_reloadsIt', async t => {
    await start(t, [tab(1, {discarded: true})], answer);
    await open();
    assert.deepEqual([browser.created, browser.reloaded], [[], [1]]);
});

test('open_tabStoppedAnswering_reloadsIt', async t => {
    await start(t, [tab(1)], never);
    await open();
    assert.deepEqual(browser.reloaded, [], 'still has time to answer');
    t.mock.timers.tick(5000);
    await settle();
    await open();
    assert.deepEqual([browser.created, browser.reloaded], [[], [1]]);
});

test('open_reloadedTabStillLoading_doesNotReloadAgain', async t => {
    await start(t, [tab(1)], never);
    t.mock.timers.tick(5000);
    await settle();
    await open();
    browser.listeners.updated(1, {status: 'loading'});
    await settle();
    await open();
    assert.deepEqual(browser.reloaded, [1]);
});

const fail = async () => {
    throw new Error('Frame with ID 0 is showing error page');
};

test('open_tabCanNotBeRead_reloadsIt', async t => {
    await start(t, [tab(1, {status: 'complete'})], fail);
    await open();
    assert.deepEqual([browser.created, browser.reloaded], [[], [1]]);
});

test('open_tabCanNotBeReadWhileLoading_leavesItAlone', async t => {
    await start(t, [tab(1, {status: 'loading'})], fail);
    await open();
    assert.deepEqual([browser.created, browser.reloaded], [[], []]);
});

test('open_tabCanBeReadAgain_leavesItAlone', async t => {
    let read = fail;
    await start(t, [tab(1, {status: 'complete'})], () => read());
    read = answer;
    t.mock.timers.tick(5000);
    await settle();
    await open();
    assert.deepEqual([browser.created, browser.reloaded], [[], []]);
});

const alert = (left, more) => ({id: 'alert-1', channel: 'example', left, max: 3, enabled: true, ...more});
const page = (alert, more) => [{result: {page: 1, access: true, loaded: null, update: null, alert, ...more}}];
const sentAlerts = () => sent.filter(message => message.type === 'tab').map(message => message.alert);

async function pass(t, seconds) {
    for (let i = 0; i < seconds; i++) {
        t.mock.timers.tick(1000);
        await settle();
    }
}

test('read_newAlert_sendsSecondReading', async t => {
    const counts = [2, 3];
    await start(t, [tab(1)], async () => page(alert(counts.shift() ?? 3)));
    assert.deepEqual(sentAlerts(), []);
    await pass(t, 1);
    assert.deepEqual(sentAlerts(), [{id: 'alert-1', left: 3, max: 3, enabled: true}]);
});

test('read_alertIdAlwaysChanges_stillSends', async t => {
    let id = 0;
    await start(t, [tab(1)], async () => page(alert(3, {id: 'alert-' + id++})));
    await pass(t, 1);
    assert.equal(sentAlerts().length, 1);
});

test('read_alertWithoutKnownTime_readsEvery5s', async t => {
    let reads = 0;
    await start(t, [tab(1)], async () => {
        reads++;
        return page(alert(3));
    });
    await pass(t, 20);
    assert.equal(reads, 6, 'at the start, 1 second later, then every 5 seconds');
});

const isPress = script => script.func.name === 'pressSnooze';
const sentResults = () => sent.filter(message => message.type === 'snooze');

/**
 * Starts with an alert that was already sent to Chatty.
 *
 * @returns {object} The scripts that were run to press the button, and how
 * often the page was read
 */
async function startWithAlert(t, {tabs = [tab(1)], read = () => page(alert(3)), press = () => [{result: 'pressed'}]} = {}) {
    const calls = {presses: [], reads: 0};
    await start(t, tabs, async (tabId, script) => {
        if (isPress(script)) {
            calls.presses.push({tabId, args: script.args, world: script.world});
            return press();
        }
        calls.reads++;
        return read(tabId);
    });
    await pass(t, 1);
    return calls;
}

async function snooze(more) {
    receive({type: 'snooze', channel: 'example', alert: 'alert-1', request: 7, ...more});
    await settle();
}

const result = result => [{type: 'snooze', channel: 'example', request: 7, result}];

test('snooze_twoTabs_usesTheOneWithTheAlert', async t => {
    const calls = await startWithAlert(t, {
        tabs: [tab(1), tab(2), tab(3)],
        read: tabId => page(tabId === 2 ? alert(3) : null, {page: tabId === 2 ? 5 : 1})
    });
    await snooze();
    assert.deepEqual(calls.presses,
            [{tabId: 2, args: ['example', 'alert-1', Date.now() + 3000], world: 'MAIN'}]);
    assert.deepEqual(sentResults(), result('pressed'));
});

test('snooze_otherAlert_answersUnavailable', async t => {
    const calls = await startWithAlert(t);
    await snooze({alert: 'alert-0'});
    assert.deepEqual([calls.presses, sentResults()], [[], result('unavailable')]);
});

test('snooze_unknownChannel_answersUnavailable', async t => {
    const calls = await startWithAlert(t);
    await snooze({channel: 'other'});
    assert.deepEqual([calls.presses, sentResults()], [[], [{...result('unavailable')[0], channel: 'other'}]]);
});

test('snooze_tabGoneOrUnloaded_answersUnavailable', async t => {
    const calls = await startWithAlert(t);
    browser.tabs = [tab(1, {discarded: true})];
    await snooze();
    browser.tabs = [tab(2)];
    await snooze({request: 8});
    assert.deepEqual(calls.presses, []);
    assert.deepEqual(sentResults().map(message => message.result), ['unavailable', 'unavailable']);
});

test('snooze_unansweredTab_answersUnavailable', async t => {
    let read = () => page(alert(3));
    const calls = await startWithAlert(t, {read: () => read()});
    read = never;
    await pass(t, 10);
    await snooze();
    await pass(t, 5);
    assert.deepEqual([calls.presses, sentResults()], [[], result('unavailable')]);
});

test('snooze_whileReading_waitsForIt', async t => {
    let finish;
    let read = () => page(alert(3));
    const calls = await startWithAlert(t, {read: () => read()});
    read = () => new Promise(resolve => finish = resolve);
    while (!finish) {
        await pass(t, 1);
    }
    await snooze();
    assert.deepEqual([calls.presses, sentResults()], [[], []]);
    finish(page(alert(3)));
    await settle();
    assert.equal(calls.presses.length, 1);
    assert.deepEqual(sentResults(), result('pressed'));
});

test('snooze_noAnswer_answersUnknownAndDoesNotRetry', async t => {
    const calls = await startWithAlert(t, {press: never});
    await snooze();
    await pass(t, 4);
    assert.deepEqual(sentResults(), []);
    await pass(t, 20);
    assert.equal(calls.presses.length, 1);
    assert.deepEqual(sentResults(), result('unknown'));
});

test('snooze_scriptFailsOrReturnsNothing_answersUnknown', async t => {
    let press = fail;
    const calls = await startWithAlert(t, {press: () => press()});
    await snooze();
    press = () => [{}];
    await snooze({request: 8});
    assert.equal(calls.presses.length, 2);
    assert.deepEqual(sentResults().map(message => message.result), ['unknown', 'unknown']);
});

test('snooze_sameRequestTwice_pressesOnce', async t => {
    const calls = await startWithAlert(t);
    await snooze();
    await snooze();
    assert.equal(calls.presses.length, 1);
    assert.deepEqual(sentResults(), result('pressed'));
});

test('snooze_invalidMessage_isIgnored', async t => {
    const calls = await startWithAlert(t);
    for (const more of [{channel: 'a/b'}, {channel: undefined}, {alert: undefined}, {alert: 1},
        {request: undefined}, {request: '7'}, {request: 1.5}]) {
        await snooze(more);
    }
    assert.deepEqual([calls.presses, sentResults()], [[], []]);
});

test('snooze_connectionReplacedMeanwhile_doesNotAnswerTheNewOne', async t => {
    let finish;
    await startWithAlert(t, {press: () => new Promise(resolve => finish = resolve)});
    await snooze();
    receive({type: 'welcome'});
    finish([{result: 'pressed'}]);
    await settle();
    assert.deepEqual(sentResults(), []);
});

test('snooze_pressed_readsEverySecond', async t => {
    const calls = await startWithAlert(t);
    await snooze();
    const before = calls.reads;
    await pass(t, 10);
    assert.ok(calls.reads - before >= 10, 'read ' + (calls.reads - before) + ' times');
    const after = calls.reads;
    await pass(t, 20);
    assert.equal(calls.reads - after, 4, 'every 5 seconds again');
});

test('snooze_unavailable_doesNotReadMore', async t => {
    const calls = await startWithAlert(t, {press: () => [{result: 'unavailable'}]});
    await snooze();
    const before = calls.reads;
    await pass(t, 3);
    assert.ok(calls.reads - before <= 1);
    assert.deepEqual(sentResults(), result('unavailable'));
});
