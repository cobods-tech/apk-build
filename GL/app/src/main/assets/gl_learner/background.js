'use strict';
let port = null;
let learning = false;

function connect() {
  try {
    port = browser.runtime.connectNative('browser');
    port.onMessage.addListener(function (msg) {
      if (!msg || !msg.cmd) return;
      if (msg.cmd === 'mode') learning = !!msg.on;
      relayToTabs(msg);
    });
    port.onDisconnect.addListener(function () {
      port = null;
      setTimeout(connect, 1000);
    });
  } catch (_) {
    setTimeout(connect, 1000);
  }
}

function relayToTabs(msg) {
  browser.tabs.query({}).then(function (list) {
    (list || []).forEach(function (tab) {
      if (tab.id == null) return;
      try { browser.tabs.sendMessage(tab.id, msg).catch(function () {}); } catch (_) {}
    });
  }).catch(function () {});
}

function sendNative(msg) {
  try {
    if (!port) connect();
    if (port) port.postMessage(msg);
  } catch (_) {}
}

browser.runtime.onMessage.addListener(function (message, sender) {
  if (!message || typeof message !== 'object') return;
  if (message.type === 'learner_ready') {
    sendNative(message);
    if (learning && sender && sender.tab && sender.tab.id != null) {
      try { browser.tabs.sendMessage(sender.tab.id, { cmd: 'mode', on: true }).catch(function () {}); } catch (_) {}
    }
    return;
  }
  sendNative(message);
});

connect();
