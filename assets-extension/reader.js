/**
 * Runs inside the mod view page, so it can't use anything outside of itself.
 * Only looks at the ad schedule the page already has, and changes nothing.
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
        update: update && copy(update)
    };
}
