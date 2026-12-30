const STATUS_TEXT = {
    'no-code': 'No pairing code yet',
    'connected': 'Connected to Chatty',
    'wrong-code': 'Chatty refused the pairing code. Copy it again from Chatty.',
    'replaced': 'Another browser is connected to Chatty. Save the code again to use this one.',
    'not-running': 'Chatty isn\'t running, or the next ad setting is off. Trying again every 30 seconds.'
};

const input = document.getElementById('code');

function showStatus(status) {
    document.getElementById('status').textContent = STATUS_TEXT[status] ?? 'Starting';
}

document.getElementById('form').addEventListener('submit', async event => {
    event.preventDefault();
    // Removed first, so that saving the same code again also connects again
    await chrome.storage.local.remove('code');
    await chrome.storage.local.set({code: input.value.trim()});
});
chrome.storage.session.onChanged.addListener(changes => {
    if (changes.status) {
        showStatus(changes.status.newValue);
    }
});
input.value = (await chrome.storage.local.get('code')).code ?? '';
showStatus((await chrome.storage.session.get('status')).status);
