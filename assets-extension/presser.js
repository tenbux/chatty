/**
 * Runs inside the mod view page, so it can't use anything outside of itself.
 * That is why finding the alert is repeated here, it has to follow the same
 * rules as in readPage.
 *
 * Presses Twitch's own Snooze button once, if it is the one that was asked for
 * and can be pressed right now.
 *
 * @param {string} channel
 * @param {string} alertId
 * @param {number} deadline When it is too late to press it, in ms
 * @returns {string} "pressed", or "unavailable" if nothing was pressed
 */
export function pressSnooze(channel, alertId, deadline) {
    // The browser can run this much later if the tab was frozen
    if (Date.now() > deadline) {
        return 'unavailable';
    }
    const root = document.getElementById('root');
    const key = root && Object.keys(root).find(name => name.startsWith('__reactContainer'));
    const start = key && root[key]?.stateNode?.current;

    const getNodes = first => {
        const nodes = [];
        const remaining = [first];
        while (remaining.length > 0) {
            const node = remaining.pop();
            if (node) {
                nodes.push(node);
                remaining.push(node.sibling, node.child);
            }
        }
        return nodes;
    };
    const alerts = getNodes(start).filter(({memoizedProps: props}) => props && typeof props === 'object'
            && props.alertType === 'incoming-ad-alert' && props.button?.clickType === 'snooze'
            && props.eventID !== undefined && props.eventID !== null);
    // Components around the alert can have the same properties
    const ids = new Set(alerts.map(alert => String(alert.memoizedProps.eventID)));
    if (ids.size !== 1 || !ids.has(alertId)) {
        return 'unavailable';
    }
    const {channelLogin, button} = alerts[0].memoizedProps;
    if (String(channelLogin).toLowerCase() !== channel || button.disabled === true) {
        return 'unavailable';
    }

    const text = [button.children].flat().join('').trim();
    // Would match any button that only shows an icon
    if (text === '') {
        return 'unavailable';
    }
    const elements = new Set(getNodes(alerts[0].child)
            .filter(node => node.type === 'button' && node.stateNode?.isConnected
                    && node.stateNode.textContent.trim() === text)
            .map(node => node.stateNode));
    const [element] = elements;
    if (elements.size !== 1 || element.disabled) {
        return 'unavailable';
    }
    element.click();
    return 'pressed';
}
