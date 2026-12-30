import {test} from 'node:test';
import assert from 'node:assert/strict';

const ADDRESS = 'https://www.twitch.tv/moderator/example';

let browser;
let connection;
let imports = 0;

/**
 * Starts the worker in a browser with the given tabs, already connected to
 * Chatty.
 */
async function start(t, tabs, read) {
    t.mock.timers.enable({apis: ['setTimeout', 'setInterval', 'Date'], now: Date.parse('2026-12-30T02:00:00Z')});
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
        scripting: {executeScript: ({target}) => read(target.tabId)},
        action: {onClicked: event('clicked')},
        alarms: {create: () => {}, onAlarm: event('alarm')}
    };
    globalThis.WebSocket = class {
        static OPEN = 1;
        readyState = 1;
        constructor() {
            connection = this;
        }
        send() {}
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
