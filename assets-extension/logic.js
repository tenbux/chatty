const READ_INTERVAL = 20000;
export const READ_INTERVAL_NEAR_AD = 5000;
const NEAR_BEFORE_AD = 120000;
const NEAR_AFTER_AD = 30000;

/**
 * @param {string} name
 * @returns {boolean} Whether this can be a channel name
 */
export function isValidChannel(name) {
    return typeof name === 'string' && /^[a-z0-9_]{1,25}$/.test(name);
}

/**
 * @param {string} url The address of a tab
 * @returns {?string} The channel name, or null if this isn't mod view
 */
export function getChannel(url) {
    const match = /^https:\/\/www\.twitch\.tv\/moderator\/([^/?#]+)/.exec(url ?? '');
    const channel = match?.[1].toLowerCase();
    return isValidChannel(channel) ? channel : null;
}

/**
 * A schedule without ads doesn't replace known times, since it can disappear
 * minutes before an ad that still runs.
 *
 * @param {?object} known The times returned for the previous message
 * @param {?object} message The message for Chatty
 * @returns {object} The ad times in ms, for each copy of the schedule
 */
export function getAdTimes(known, message) {
    const getTimes = name => {
        const ads = message?.[name]?.ads ?? [];
        return ads.length > 0 ? ads.map(ad => Date.parse(ad.at)) : known?.[name] ?? [];
    };
    return {loaded: getTimes('loaded'), update: getTimes('update')};
}

/**
 * @param {object} adTimes From getAdTimes
 * @param {number} now
 * @returns {number} How many ms to wait before reading the page again
 */
export function getReadInterval(adTimes, now) {
    const isNearAd = [...adTimes.loaded, ...adTimes.update].some(time => {
        const remaining = time - now;
        return remaining <= NEAR_BEFORE_AD && remaining >= -NEAR_AFTER_AD;
    });
    return isNearAd ? READ_INTERVAL_NEAR_AD : READ_INTERVAL;
}

/**
 * @param {Promise} promise
 * @param {number} ms
 * @returns {Promise} The result, or null if there is none in time
 */
export function withTimeout(promise, ms) {
    let timer;
    const timeout = new Promise(resolve => {
        timer = setTimeout(resolve, ms, null);
    });
    return Promise.race([promise, timeout]).finally(() => clearTimeout(timer));
}

/**
 * @param {Array<?object>} results What was read from each tab of a channel
 * @returns {?object} The result from the page that was loaded last
 */
export function newest(results) {
    return results.reduce((best, result) => result && (!best || result.page > best.page) ? result : best, null);
}

// Missing values stay undefined, which leaves them out of the JSON. Chatty
// treats a missing list differently from an empty one.
function toSchedule(raw) {
    if (!raw) {
        return null;
    }
    const schedule = {};
    if (raw.scheduleUpdateType) {
        schedule.kind = raw.scheduleUpdateType;
    }
    if (raw.adSchedule) {
        schedule.ads = raw.adSchedule.map(ad => ({at: ad.runAtTime, seconds: ad.durationSeconds}));
    }
    if (raw.snooze) {
        schedule.snooze = {};
        const names = {left: 'currentAmount', max: 'maxAmount', nextAt: 'refreshAt'};
        for (const [name, rawName] of Object.entries(names)) {
            if (raw.snooze[rawName] !== undefined) {
                schedule.snooze[name] = raw.snooze[rawName];
            }
        }
    }
    return schedule;
}

// A tab that is changing to another channel can still show the old alert
function toAlert(channel, raw) {
    if (raw?.channel !== channel) {
        return null;
    }
    const {channel: _, ...alert} = raw;
    return alert;
}

/**
 * @param {string} channel
 * @param {object} raw What was read from the page
 * @returns {object} The message for Chatty
 */
export function toTabMessage(channel, raw) {
    return {
        type: 'tab',
        channel,
        page: raw.page,
        access: raw.access,
        loaded: toSchedule(raw.loaded),
        update: toSchedule(raw.update),
        alert: toAlert(channel, raw.alert)
    };
}
