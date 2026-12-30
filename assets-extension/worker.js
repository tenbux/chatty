import {
    getAdTimes, getChannel, getReadInterval, isValidChannel, newest, READ_INTERVAL_NEAR_AD, toTabMessage, withTimeout
} from './logic.js';
import {readPage} from './reader.js';

const ADDRESS = 'ws://127.0.0.1:41325';
const PROTOCOL_VERSION = 1;
const CLOSE_NOT_PAIRED = 4001;
const CLOSE_REPLACED = 4002;
const CHECK_INTERVAL = 5000;
const READ_TIMEOUT = 5000;
const PING_INTERVAL = 20000;
const SECOND_READ_DELAY = 1000;

let socket = null;
let isPaired = false;
let timers = [];
// Channels with a mod view tab since the connection was made
let channels = new Map();
// When each tab that hasn't answered yet was asked, a frozen one only answers
// once it is used again
const unanswered = new Map();
// Tabs that couldn't be read, for example because they crashed or show an error
const failed = new Set();
let opening = Promise.resolve();

function setStatus(status) {
    chrome.storage.session.set({status});
}

function send(message) {
    if (isPaired && socket.readyState === WebSocket.OPEN) {
        socket.send(JSON.stringify(message));
    }
}

async function connect() {
    const {code} = await chrome.storage.local.get('code');
    const {status} = await chrome.storage.session.get('status');
    if (!code) {
        setStatus('no-code');
        return;
    }
    // Otherwise two browsers would keep taking the connection from each other
    if (socket || status === 'replaced') {
        return;
    }
    const current = new WebSocket(ADDRESS);
    socket = current;
    current.onopen = () => current.send(JSON.stringify({type: 'hello', version: PROTOCOL_VERSION, code}));
    current.onmessage = event => {
        if (socket === current) {
            onMessage(JSON.parse(event.data));
        }
    };
    current.onclose = event => {
        if (socket === current) {
            onClose(event.code);
        }
    };
}

function onMessage(message) {
    if (message.type === 'welcome') {
        isPaired = true;
        channels = new Map();
        setStatus('connected');
        timers = [
            setInterval(check, CHECK_INTERVAL),
            // Also keeps the browser from stopping this worker
            setInterval(send, PING_INTERVAL, {type: 'ping'})
        ];
        check();
    }
    else if (message.type === 'open' && isValidChannel(message.channel)) {
        // One after the other, so that asking twice doesn't open two tabs
        opening = opening.then(() => openModView(message.channel))
                .catch(error => console.warn('Opening mod view failed:', error));
    }
}

function onClose(closeCode) {
    socket = null;
    isPaired = false;
    timers.forEach(clearInterval);
    timers = [];
    setStatus({[CLOSE_NOT_PAIRED]: 'wrong-code', [CLOSE_REPLACED]: 'replaced'}[closeCode] ?? 'not-running');
}

async function getModViewTabs() {
    const tabs = new Map();
    for (const tab of await chrome.tabs.query({})) {
        const channel = getChannel(tab.pendingUrl || tab.url);
        if (channel) {
            tabs.set(channel, [...tabs.get(channel) ?? [], tab]);
        }
    }
    return tabs;
}

async function openModView(channel) {
    const [tab] = (await getModViewTabs()).get(channel) ?? [];
    const isStuck = tab && (Date.now() - unanswered.get(tab.id) >= READ_TIMEOUT
            || (failed.has(tab.id) && tab.status !== 'loading'));
    if (!tab) {
        await chrome.tabs.create({url: 'https://www.twitch.tv/moderator/' + channel, active: false});
    }
    else if (tab.discarded || isStuck) {
        // Otherwise it can stay like this until it is looked at
        await chrome.tabs.reload(tab.id);
    }
}

async function check() {
    if (!isPaired) {
        return;
    }
    const tabs = await getModViewTabs();
    for (const channel of channels.keys()) {
        if (!tabs.has(channel)) {
            channels.delete(channel);
            send({type: 'closed', channel});
        }
    }
    for (const [channel, channelTabs] of tabs) {
        if (!channels.has(channel)) {
            channels.set(channel, {isReading: false, nextRead: 0, adTimes: getAdTimes(), alertId: null, alertTab: null});
        }
        const state = channels.get(channel);
        if (!state.isReading && Date.now() >= state.nextRead) {
            readChannel(channel, channelTabs, state);
        }
    }
}

/**
 * Reads a channel without waiting for the next check.
 */
async function readNow(channel, state, isSecondRead) {
    const tabs = (await getModViewTabs()).get(channel);
    if (tabs && isPaired && channels.get(channel) === state && !state.isReading) {
        await readChannel(channel, tabs, state, isSecondRead);
    }
}

async function readChannel(channel, tabs, state, isSecondRead) {
    state.isReading = true;
    const started = Date.now();
    const raw = newest(await Promise.all(tabs.map(readTab)));
    state.isReading = false;
    // The tab or connection can be gone by now
    if (channels.get(channel) !== state) {
        return;
    }
    const message = raw && toTabMessage(channel, raw);
    if (message) {
        const alertId = message.alert?.id ?? null;
        const isNewAlert = alertId !== null && alertId !== state.alertId;
        state.adTimes = getAdTimes(state.adTimes, message);
        state.alertId = alertId;
        state.alertTab = alertId === null ? null : raw.tabId;
        if (isNewAlert && !isSecondRead) {
            // The number of snoozes can be wrong when the alert has just
            // appeared. The second reading is always sent, even if the id
            // changed again, so that this can't go on forever.
            setTimeout(readNow, SECOND_READ_DELAY, channel, state, true);
        }
        else {
            send(message);
        }
    }
    const isLoading = !raw || (raw.access === null && !raw.loaded && !raw.update);
    // A bit less, so that it isn't just missed by the check that is due
    state.nextRead = started - CHECK_INTERVAL / 2
            + (isLoading ? CHECK_INTERVAL
                : state.alertId !== null ? READ_INTERVAL_NEAR_AD : getReadInterval(state.adTimes, started));
}

async function readTab(tab) {
    if (tab.discarded || unanswered.has(tab.id)) {
        return null;
    }
    unanswered.set(tab.id, Date.now());
    try {
        if (tab.autoDiscardable) {
            await chrome.tabs.update(tab.id, {autoDiscardable: false});
        }
        const reading = chrome.scripting.executeScript({
            target: {tabId: tab.id},
            world: 'MAIN',
            injectImmediately: true,
            func: readPage
        }).finally(() => unanswered.delete(tab.id));
        const results = await withTimeout(reading, READ_TIMEOUT);
        failed.delete(tab.id);
        const result = results?.[0]?.result;
        return result ? {...result, tabId: tab.id} : null;
    }
    catch (error) {
        // Normal while a tab is being closed or loaded
        unanswered.delete(tab.id);
        failed.add(tab.id);
        console.debug('Reading mod view failed:', error);
        return null;
    }
}

chrome.tabs.onRemoved.addListener(tabId => {
    unanswered.delete(tabId);
    failed.delete(tabId);
    check();
});
chrome.tabs.onUpdated.addListener((tabId, change) => {
    if (change.status === 'loading') {
        // The new page can answer even if the old one never did
        unanswered.delete(tabId);
        failed.delete(tabId);
    }
    if (change.status || change.url) {
        check();
    }
});
chrome.storage.onChanged.addListener(async (changes, area) => {
    if (area === 'local' && changes.code?.newValue) {
        const previous = socket;
        onClose();
        previous?.close();
        await chrome.storage.session.set({status: 'not-running'});
        connect();
    }
});
chrome.action.onClicked.addListener(() => chrome.runtime.openOptionsPage());
chrome.alarms.onAlarm.addListener(connect);
chrome.alarms.create('connect', {periodInMinutes: 0.5});
connect();
