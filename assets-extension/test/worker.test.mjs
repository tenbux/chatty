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
