Chatty Mod View
===============

Browser extension for Chromium-based browsers (version 116 or newer). It tells
Chatty when the next ad is due in channels you moderate, which Twitch only
shows in mod view, and lets you snooze it from Chatty.

Setup
-----

1. In Chatty, go to `Settings > Messages` and turn on `Show when the next ad
   starts`. Click `Copy pairing code`.
2. In the browser, open the extensions page (for example `vivaldi:extensions`
   or `chrome://extensions`), turn on `Developer mode`, choose `Load unpacked`
   and select this folder.
3. Click the extension's button, paste the code and save. The status changes to
   `Connected to Chatty`.

A channel's mod view has to be open in a tab, which can be in the background.
Chatty shows a button to open it.

What Chatty shows next to the input box if there is no time to show:

* `Ad ?`: Not connected, click it to open mod view. The tooltip says so if the
  extension itself isn't connected.
* `Ad ...`: Connected, waiting for the ad schedule.
* `Ad n/a`: Connected, but mod view didn't provide the ad schedule.
* `No ads`: Connected, but no upcoming ad is scheduled.

What it does
------------

* Reads the ad schedule from open mod view tabs every 20 seconds, and every 5
  seconds around an ad.
* Presses Twitch's own Snooze button when you click `Snooze` in Chatty, once per
  click. It never does this by itself, and it doesn't click or change anything
  else on the page.
* Sends the schedule and Twitch's ad alert to Chatty on the same computer
  (`127.0.0.1:41325`).
* Opens mod view in a background tab when Chatty asks for it. If there already
  is a tab for that channel that is unloaded, crashed or not responding, it is
  reloaded instead.

It doesn't read or send cookies, logins or chat messages.

If the folder is moved, the browser treats it as a new extension, so it has to
be loaded and paired again.

Tests
-----

    node --test 'assets-extension/test/*.mjs'
