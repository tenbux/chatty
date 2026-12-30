/**
 * Makes the given React tree the one that scripts find in the page.
 */
export function setPage(tree, key = '__reactContainer$x') {
    globalThis.document = {
        getElementById: id => id === 'root' ? {[key]: {stateNode: {current: tree}}} : null
    };
}

export function hooks(...states) {
    return states.reduceRight((next, memoizedState) => ({memoizedState, next}), null);
}

/**
 * Runs a function like the browser does, which sends it to the page as text, so
 * it can't use anything around it.
 */
export const runInPage = (func, ...args) => new Function('...args', 'return (' + func + ')(...args)')(...args);

/**
 * A button on the page that counts how often it was clicked.
 */
export function element(textContent, more) {
    return {
        textContent, disabled: false, isConnected: true, clicks: 0,
        click() {
            this.clicks++;
        },
        ...more
    };
}

/**
 * Twitch's alert for an upcoming ad.
 *
 * @param {Array<object>} elements The buttons that are shown for it
 * @param {object} more Properties that are different
 * @param {object} button Properties of the alert's button that are different
 */
export function adAlert(elements, more, button) {
    const [first, ...others] = elements.map(stateNode => ({type: 'button', stateNode, memoizedProps: {}}));
    if (first) {
        others.reduce((previous, next) => previous.sibling = next, first);
    }
    return {
        memoizedProps: {
            eventID: 'alert-1', channelLogin: 'Some_Channel', alertType: 'incoming-ad-alert', snoozeBank: 3,
            button: {clickType: 'snooze', disabled: false, children: 'Snooze 3/3', ...button},
            ...more
        },
        child: {memoizedProps: {}, child: first}
    };
}

/**
 * The same alert, passed on by a component around it.
 */
export const wrapped = alert => ({memoizedProps: alert.memoizedProps, child: alert});

export const runAdAlert = elements => adAlert(elements,
        {alertType: 'auto-snoozed-alert'}, {clickType: 'run-ad', children: 'Run Ad'});
