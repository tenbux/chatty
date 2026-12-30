import {test, afterEach} from 'node:test';
import assert from 'node:assert/strict';
import {pressSnooze} from '../presser.js';
import {adAlert, element, runAdAlert, runInPage, setPage, wrapped} from './fixtures/page.mjs';

const press = ({channel = 'some_channel', alert = 'alert-1', deadline = Date.now() + 3000} = {}) =>
    runInPage(pressSnooze, channel, alert, deadline);
const clicks = elements => elements.map(({clicks}) => clicks);

afterEach(() => delete globalThis.document);

function assertNotPressed(elements, tree, request) {
    setPage(tree);
    assert.equal(press(request), 'unavailable');
    assert.deepEqual(clicks(elements), elements.map(() => 0));
}

test('press_enabledSnooze_clicksOnce', () => {
    const elements = [element('Dismiss'), element(' Snooze 3/3 ')];
    setPage({child: adAlert(elements)});
    assert.equal(press(), 'pressed');
    assert.deepEqual(clicks(elements), [0, 1]);
});

test('press_sameAlertOnNestedComponents_clicksOnce', () => {
    const elements = [element('Snooze 3/3')];
    setPage(wrapped(wrapped(adAlert(elements))));
    assert.equal(press(), 'pressed');
    assert.deepEqual(clicks(elements), [1]);
});

test('press_buttonTextInParts_clicksOnce', () => {
    const elements = [element('Snooze 3/3')];
    setPage(adAlert(elements, {}, {children: ['Snooze ', 3, '/', 3]}));
    assert.equal(press(), 'pressed');
    assert.deepEqual(clicks(elements), [1]);
});

test('press_buttonOutsideTheAlert_clicksNothing', () => {
    const elements = [element('Snooze 3/3')];
    assertNotPressed(elements,
            {child: {...adAlert([]), sibling: {type: 'button', stateNode: elements[0], memoizedProps: {}}}});
});

test('press_runAdAlert_clicksNothing', () => {
    const elements = [element('Dismiss'), element('Run Ad')];
    assertNotPressed(elements, runAdAlert(elements));
});

test('press_otherAlertId_clicksNothing', () => {
    const elements = [element('Snooze 3/3')];
    assertNotPressed(elements, adAlert(elements), {alert: 'alert-2'});
});

test('press_otherChannel_clicksNothing', () => {
    const elements = [element('Snooze 3/3')];
    assertNotPressed(elements, adAlert(elements), {channel: 'other_channel'});
});

test('press_twoAlerts_clicksNothing', () => {
    const elements = [element('Snooze 3/3')];
    assertNotPressed(elements, {child: {...adAlert(elements), sibling: adAlert([], {eventID: 'alert-2'})}});
});

test('press_disabled_clicksNothing', () => {
    const elements = [element('Snooze 3/3')];
    assertNotPressed(elements, adAlert(elements, {}, {disabled: true}));
    const disabled = [element('Snooze 3/3', {disabled: true})];
    assertNotPressed(disabled, adAlert(disabled));
});

test('press_pastDeadline_clicksNothing', () => {
    const elements = [element('Snooze 3/3')];
    assertNotPressed(elements, adAlert(elements), {deadline: Date.now() - 1});
});

test('press_twoMatchingButtons_clicksNothing', () => {
    const elements = [element('Snooze 3/3'), element('Snooze 3/3')];
    assertNotPressed(elements, adAlert(elements));
});

test('press_buttonNotShown_clicksNothing', () => {
    const elements = [element('Dismiss'), element('Snooze 3/3', {isConnected: false})];
    assertNotPressed(elements, adAlert(elements));
});

test('press_buttonTextMissing_clicksNothing', () => {
    for (const children of [undefined, null, '', ' ']) {
        const elements = [element(''), element('Snooze 3/3')];
        assertNotPressed(elements, adAlert(elements, {}, {children}));
    }
});

test('press_pageNotReady_returnsUnavailable', () => {
    globalThis.document = {getElementById: () => null};
    assert.equal(press(), 'unavailable');
});
