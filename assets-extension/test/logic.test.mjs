import {test, afterEach} from 'node:test';
import assert from 'node:assert/strict';
import {getAdTimes, getChannel, getReadInterval, isValidChannel, newest, toTabMessage, withTimeout} from '../logic.js';
import {readPage} from '../reader.js';
import {adAlert, element, hooks, runAdAlert, runInPage, setPage, wrapped} from './fixtures/page.mjs';

const NOW = Date.parse('2026-12-30T02:00:00Z');
const at = seconds => new Date(NOW + seconds * 1000).toISOString();
const schedule = (...times) => ({ads: times.map(time => ({at: time, seconds: 120}))});

test('getChannel_modViewAddress_returnsChannel', () => {
    assert.equal(getChannel('https://www.twitch.tv/moderator/some_channel'), 'some_channel');
    assert.equal(getChannel('https://www.twitch.tv/moderator/Some_Channel/?a=b#c'), 'some_channel');
});

test('getChannel_otherAddress_returnsNull', () => {
    for (const url of [undefined, '', 'https://www.twitch.tv/some_channel',
        'https://www.twitch.tv/moderator/', 'https://www.twitch.tv/moderator/some-channel',
        'https://www.twitch.tv.example.com/moderator/some_channel',
        'https://example.com/https://www.twitch.tv/moderator/some_channel',
        'http://www.twitch.tv/moderator/some_channel', 'https://www.twitch.tv/moderator/' + 'a'.repeat(26)]) {
        assert.equal(getChannel(url), null, String(url));
    }
});

test('isValidChannel_onlyAcceptsNames', () => {
    assert.ok(isValidChannel('some_channel1'));
    for (const name of [undefined, null, 5, '', '../x', 'Some', 'a b', 'a'.repeat(26), 'abc\n']) {
        assert.ok(!isValidChannel(name), String(name));
    }
});

const getInterval = message => getReadInterval(getAdTimes(undefined, message), NOW);

test('getReadInterval_farFromAd_is20s', () => {
    assert.equal(getInterval(undefined), 20000);
    assert.equal(getInterval({loaded: null, update: null}), 20000);
    assert.equal(getInterval({loaded: {}, update: {}}), 20000);
    assert.equal(getInterval({loaded: schedule(at(121)), update: schedule(at(-31))}), 20000);
    assert.equal(getInterval({loaded: schedule('invalid'), update: null}), 20000);
});

test('getReadInterval_aroundAd_is5s', () => {
    for (const seconds of [120, 0, -30]) {
        assert.equal(getInterval({loaded: null, update: schedule(at(seconds))}), 5000);
        assert.equal(getInterval({loaded: schedule(at(5000), at(seconds)), update: null}), 5000);
    }
});

test('getReadInterval_scheduleGoneNearAd_staysShort', () => {
    const old = schedule(at(-5000));
    const known = getAdTimes(undefined, {loaded: old, update: schedule(at(60))});
    for (const update of [null, {}, {ads: []}, {kind: 'ClearSchedule'}, {kind: 'ClearSchedule', ads: []}]) {
        const times = getAdTimes(known, {loaded: old, update});
        assert.equal(getReadInterval(times, NOW), 5000, JSON.stringify(update));
        assert.equal(getReadInterval(times, NOW + 91000), 20000, 'the ad is over');
    }
});

test('getReadInterval_adMoved_usesNewTime', () => {
    const known = getAdTimes(undefined, {loaded: null, update: schedule(at(60))});
    assert.equal(getReadInterval(getAdTimes(known, {loaded: null, update: schedule(at(360))}), NOW), 20000);
});

test('withTimeout_noAnswer_returnsNull', async () => {
    assert.equal(await withTimeout(new Promise(() => {}), 10), null);
});

test('withTimeout_answer_returnsIt', async () => {
    assert.equal(await withTimeout(Promise.resolve(7), 1000), 7);
});

test('withTimeout_error_isPassedOn', async () => {
    await assert.rejects(withTimeout(Promise.reject(new Error('gone')), 1000), /gone/);
});

test('newest_returnsLatestPageThatAnswered', () => {
    assert.deepEqual(newest([{page: 1}, null, {page: 3}, {page: 2}]), {page: 3});
    assert.equal(newest([null]), null);
    assert.equal(newest([]), null);
});

test('toTabMessage_fullData_usesOwnNames', () => {
    assert.deepEqual(toTabMessage('some_channel', {
        page: 1000,
        access: true,
        loaded: {adSchedule: [{runAtTime: at(60), durationSeconds: 90}], snooze: {}},
        update: {
            scheduleUpdateType: 'AutoSnooze',
            adSchedule: [{runAtTime: at(360), durationSeconds: 120}],
            snooze: {currentAmount: 0, maxAmount: 3, refreshAt: at(3600)}
        }
    }), {
        type: 'tab', channel: 'some_channel', page: 1000, access: true,
        loaded: {ads: [{at: at(60), seconds: 90}], snooze: {}},
        update: {
            kind: 'AutoSnooze',
            ads: [{at: at(360), seconds: 120}],
            snooze: {left: 0, max: 3, nextAt: at(3600)}
        },
        alert: null
    });
});

test('toTabMessage_missingAndEmptyList_areDifferent', () => {
    const message = toTabMessage('some_channel', {
        page: 1, access: null, loaded: {adSchedule: []}, update: {scheduleUpdateType: 'Reminder'}
    });
    // Compared as text, because that is what leaves out missing values
    assert.equal(JSON.stringify(message), '{"type":"tab","channel":"some_channel","page":1,"access":null,'
            + '"loaded":{"ads":[]},"update":{"kind":"Reminder"},"alert":null}');
});

test('toTabMessage_nothingFound_isNull', () => {
    const message = toTabMessage('some_channel', {page: 1, access: null, loaded: null, update: null});
    assert.equal(message.loaded, null);
    assert.equal(message.update, null);
});

const readInPage = () => runInPage(readPage);

afterEach(() => delete globalThis.document);

const density = {
    isAdScheduleEnabled: true,
    adSchedule: [{runAtTime: at(60), durationSeconds: 120, other: 'x'}],
    snooze: {durationSeconds: 300}
};
const update = {
    scheduleUpdateType: 'AutoSnooze',
    adSchedule: [{runAtTime: at(360), durationSeconds: 120, autoAdId: 'x'}],
    snooze: {currentAmount: 2, maxAmount: 3, refreshAt: at(3600), durationSeconds: 300}
};

test('readPage_outdatedLoadedCopy_returnsBothCopies', () => {
    setPage({
        child: {
            memoizedProps: {canViewAdSchedule: true, data: {user: {login: 'x', adProperties: {density}}}},
            memoizedState: hooks(null, 5, {current: {adsScheduleUpdate: update}}),
            sibling: {memoizedProps: 'text', memoizedState: {isObjectWithoutHooks: true}}
        }
    });
    assert.deepEqual(readInPage(), {
        page: Math.floor(performance.timeOrigin),
        access: true,
        loaded: {adSchedule: [{runAtTime: at(60), durationSeconds: 120}], snooze: {}},
        update: {
            scheduleUpdateType: 'AutoSnooze',
            adSchedule: [{runAtTime: at(360), durationSeconds: 120}],
            snooze: {currentAmount: 2, maxAmount: 3, refreshAt: at(3600)}
        },
        alert: null
    });
});

test('readPage_updateWithoutAdSchedule_leavesItOut', () => {
    setPage({memoizedState: hooks({adsScheduleUpdate: {scheduleUpdateType: 'Reminder'}})});
    assert.deepEqual(readInPage().update, {scheduleUpdateType: 'Reminder'});
});

test('readPage_noAccessAnywhere_returnsFalse', () => {
    setPage({memoizedProps: {canViewAdSchedule: false}, child: {memoizedProps: {}}});
    assert.equal(readInPage().access, false);
});

test('readPage_accessInOnePlace_returnsTrue', () => {
    setPage({memoizedProps: {canViewAdSchedule: true}, child: {memoizedProps: {canViewAdSchedule: false}}});
    assert.equal(readInPage().access, true);
});

test('readPage_nothingFound_returnsNulls', () => {
    setPage({memoizedProps: {}});
    const {access, loaded, update} = readInPage();
    assert.deepEqual({access, loaded, update}, {access: null, loaded: null, update: null});
});

test('readPage_noReactRoot_returnsNull', () => {
    setPage(null, 'other');
    assert.equal(readInPage(), null);
    globalThis.document = {getElementById: () => null};
    assert.equal(readInPage(), null);
});

test('readPage_incomingAdAlert_returnsIt', () => {
    setPage({
        memoizedState: hooks({adsScheduleUpdate: update}),
        child: adAlert([element('Dismiss'), element(' Snooze 3/3 ')])
    });
    assert.deepEqual(readInPage().alert,
            {id: 'alert-1', channel: 'some_channel', left: 3, max: 3, enabled: true});
});

test('readPage_alertWithoutCounts_leavesThemOut', () => {
    setPage(adAlert([element('Snooze 3/3')], {eventID: 5, snoozeBank: undefined}));
    assert.deepEqual(readInPage().alert, {id: '5', channel: 'some_channel', enabled: true});
});

test('readPage_autoSnoozedAlertWithRunAd_returnsNull', () => {
    setPage(runAdAlert([element('Run Ad')]));
    assert.equal(readInPage().alert, null);
});

test('readPage_noAlert_returnsNull', () => {
    setPage({memoizedProps: {}});
    assert.equal(readInPage().alert, null);
});

test('readPage_twoAlerts_returnsNull', () => {
    setPage({child: {...adAlert([element('Snooze 3/3')]), sibling: adAlert([], {eventID: 'alert-2'})}});
    assert.equal(readInPage().alert, null);
});

test('readPage_sameAlertOnNestedComponents_isOne', () => {
    setPage(wrapped(wrapped(adAlert([element('Snooze 3/3')]))));
    assert.deepEqual(readInPage().alert, {id: 'alert-1', channel: 'some_channel', left: 3, enabled: true});
});

test('readPage_buttonNotShown_isNotEnabled', () => {
    for (const elements of [[], [element('Dismiss')], [element('Snooze 3/3', {isConnected: false})],
        [element('Snooze 3/3', {disabled: true})], [element('Snooze 3/3'), element('Snooze 3/3')]]) {
        setPage(adAlert(elements));
        assert.equal(readInPage().alert.enabled, false, JSON.stringify(elements));
    }
});

test('readPage_buttonDisabledInAlert_isNotEnabled', () => {
    setPage(adAlert([element('Snooze 3/3')], {}, {disabled: true}));
    assert.equal(readInPage().alert.enabled, false);
});

test('readPage_buttonTextMissing_isNotEnabled', () => {
    for (const children of [undefined, null, '', ' ']) {
        setPage(adAlert([element(''), element('Snooze 3/3')], {}, {children}));
        assert.equal(readInPage().alert.enabled, false);
    }
});

test('readPage_alert_clicksNothing', () => {
    const buttons = [element('Dismiss'), element('Snooze 3/3')];
    setPage(adAlert(buttons));
    readInPage();
    assert.deepEqual(buttons.map(button => button.clicks), [0, 0]);
});

const withAlert = alert => ({page: 1, access: true, loaded: null, update: null, alert});

test('toTabMessage_alert_isSentWithoutChannel', () => {
    const alert = {id: 'x', channel: 'some_channel', left: 3, max: 3, enabled: true};
    assert.deepEqual(toTabMessage('some_channel', withAlert(alert)).alert,
            {id: 'x', left: 3, max: 3, enabled: true});
    assert.equal(toTabMessage('some_channel', withAlert(null)).alert, null);
});

test('toTabMessage_alertOfOtherChannel_isNull', () => {
    const alert = {id: 'x', channel: 'other_channel', left: 3, max: 3, enabled: true};
    assert.equal(toTabMessage('some_channel', withAlert(alert)).alert, null);
});
