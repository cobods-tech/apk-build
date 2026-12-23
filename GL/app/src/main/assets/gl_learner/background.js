'use strict';

// Relay every content-script message to the native application and send
// native commands (replay / extract / mode) back to the originating tab.
browser.runtime.onMessage.addListener(function (message, sender) {
  if (!message || typeof message !== 'object') return;
  var tabId = sender && sender.tab && sender.tab.id != null ? sender.tab.id : null;
  try {
    var pending = browser.runtime.sendNativeMessage('browser', message);
    if (pending && typeof pending.then === 'function') {
      pending.then(function (resp) {
        if (!resp || !resp.cmds || !resp.cmds.length || tabId == null) return;
        resp.cmds.forEach(function (cmd) {
          try { browser.tabs.sendMessage(tabId, cmd).catch(function () {}); } catch (_) {}
        });
      }).catch(function () {});
    }
  } catch (_) {}
});
