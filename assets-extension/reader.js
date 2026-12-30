/**
 * Runs inside the mod view page, so it can't use anything outside of itself.
 * Only looks at the ad schedule and the alert for an upcoming ad that the page
 * already has, and changes nothing.
 *
 * The page keeps two copies: the one it loaded at the start, which it doesn't
 * always bring up to date, and the last update it received.
 *
 * @returns {?object} null if the page isn't ready
 */
export function readPage() {
    const root = document.getElementById('root');
    const key = root && Object.keys(root).find(name => name.startsWith('__reactContainer'));
    const start = key && root[key]?.stateNode?.current;
    if (!start) {
        return null;
    }

    const maxHooks = 80;
    const pick = (from, names) => {
        const result = {};
        for (const name of names) {
            if (from[name] !== undefined && from[name] !== null) {
                result[name] = from[name];
            }
        }
        return result;
    };
    const copy = from => {
        const result = pick(from, ['scheduleUpdateType']);
        if (Array.isArray(from.adSchedule)) {
            result.adSchedule = from.adSchedule.map(ad => pick(ad, ['runAtTime', 'durationSeconds']));
        }
        if (from.snooze) {
            result.snooze = pick(from.snooze, ['currentAmount', 'maxAmount', 'refreshAt']);
        }
        return result;
    };
    const getUpdate = state => {
        try {
            return state?.current?.adsScheduleUpdate ?? state?.adsScheduleUpdate;
        }
        catch {
            // Throws if it refers to the window of an embedded page, which
            // can't be the schedule
            return undefined;
        }
    };
    // The alert's button as it is on the page has to be the only one with its
    // text, or it isn't clear which one belongs to the alert
    const isButtonEnabled = alert => {
        const getText = value => [value].flat().join('').trim();
        const text = getText(alert.memoizedProps.button.children);
        // Would match any button that only shows an icon
        if (text === '') {
            return false;
        }
        const found = new Set();
        const nodes = [alert.child];
        while (nodes.length > 0) {
            const node = nodes.pop();
            if (node) {
                nodes.push(node.sibling, node.child);
                const element = node.type === 'button' && node.stateNode;
                if (element && element.isConnected && element.textContent.trim() === text) {
                    found.add(element);
                }
            }
        }
        return alert.memoizedProps.button.disabled !== true && found.size === 1 && ![...found][0].disabled;
    };
    const getAlert = (alerts, max) => {
        // Components around the alert can have the same properties
        if (new Set(alerts.map(alert => String(alert.memoizedProps.eventID))).size !== 1) {
            return null;
        }
        const {eventID, channelLogin, snoozeBank} = alerts[0].memoizedProps;
        const result = {id: String(eventID), channel: String(channelLogin).toLowerCase()};
        if (typeof snoozeBank === 'number') {
            result.left = snoozeBank;
        }
        if (typeof max === 'number') {
            result.max = max;
        }
        result.enabled = isButtonEnabled(alerts[0]);
        return result;
    };

    const alerts = [];
    let access = null;
    let loaded = null;
    let update = null;
    const remaining = [start];
    while (remaining.length > 0) {
        const node = remaining.pop();
        if (node.sibling) {
            remaining.push(node.sibling);
        }
        if (node.child) {
            remaining.push(node.child);
        }
        const props = node.memoizedProps;
        if (props && typeof props === 'object') {
            if (typeof props.canViewAdSchedule === 'boolean') {
                access = access || props.canViewAdSchedule;
            }
            loaded ??= props.data?.user?.adProperties?.density ?? null;
            if (props.alertType === 'incoming-ad-alert' && props.button?.clickType === 'snooze'
                    && props.eventID !== undefined && props.eventID !== null) {
                alerts.push(node);
            }
        }
        let hook = node.memoizedState;
        for (let i = 0; !update && i < maxHooks && hook && typeof hook === 'object' && 'next' in hook; i++) {
            update = getUpdate(hook.memoizedState) ?? null;
            hook = hook.next;
        }
    }
    return {
        page: Math.floor(performance.timeOrigin),
        access,
        loaded: loaded && copy(loaded),
        update: update && copy(update),
        alert: getAlert(alerts, update?.snooze?.maxAmount ?? loaded?.snooze?.maxAmount)
    };
}
