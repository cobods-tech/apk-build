(function () {
  if (window.__glLearnerReady) return;
  window.__glLearnerReady = true;
  var learning = false;

  function cssEsc(v) { return (window.CSS && CSS.escape) ? CSS.escape(v) : String(v).replace(/[^a-zA-Z0-9_-]/g, '\\$&'); }
  function selector(el) {
    if (!el || el.nodeType !== 1) return '';
    if (el.id) return '#' + cssEsc(el.id);
    var tag = el.tagName.toLowerCase();
    var attrs = ['name', 'data-testid', 'data-test', 'aria-label', 'placeholder'];
    for (var i = 0; i < attrs.length; i++) {
      var v = el.getAttribute(attrs[i]);
      if (v && v.length < 60) return tag + '[' + attrs[i] + '="' + String(v).replace(/"/g, '\\"') + '"]';
    }
    var parts = [];
    var node = el;
    while (node && node.nodeType === 1 && node !== document.documentElement) {
      var n = node.tagName.toLowerCase();
      if (node.id) { parts.unshift('#' + cssEsc(node.id)); break; }
      var p = node.parentElement;
      if (!p) break;
      var ix = 1, sib = node;
      while ((sib = sib.previousElementSibling)) { if (sib.tagName === node.tagName) ix++; }
      parts.unshift(n + ':nth-of-type(' + ix + ')');
      node = p;
    }
    return parts.join('>');
  }
  function post(obj) { try { browser.runtime.sendMessage(obj); } catch (_) {} }
  function sensitive(el) {
    if (!el) return false;
    var t = (el.type || '').toLowerCase();
    return t === 'password' || /pass|密码/i.test((el.name || '') + ' ' + (el.id || '') + ' ' + (el.placeholder || ''));
  }
  function sendStep(step) {
    if (!learning) return;
    step.url = location.href;
    step.s = selector(step.el);
    delete step.el;
    post({ type: 'learn_step', step: step, url: location.href });
  }
  var inputTimer = null, pendingInput = null;
  document.addEventListener('click', function (e) {
    if (!learning) return;
    var t = e.target;
    if (!t || !t.closest) return;
    var el = t.closest('a,button,input,select,textarea,label,[role="button"],[onclick]');
    if (!el) return;
    if (el.tagName === 'INPUT' && (el.type === 'checkbox' || el.type === 'radio')) {
      sendStep({ t: 'check', el: el, checked: !!el.checked });
      return;
    }
    sendStep({ t: 'click', el: el, text: (el.innerText || el.value || el.getAttribute('aria-label') || '').trim().slice(0, 40) });
  }, true);
  document.addEventListener('input', function (e) {
    if (!learning) return;
    var el = e.target;
    if (!el || !/^(INPUT|TEXTAREA)$/.test(el.tagName)) return;
    if (el.type === 'checkbox' || el.type === 'radio' || el.type === 'file') return;
    pendingInput = el;
    clearTimeout(inputTimer);
    inputTimer = setTimeout(function () {
      if (!pendingInput || !learning) return;
      var value = sensitive(pendingInput) ? '' : String(pendingInput.value || '').slice(0, 300);
      sendStep({ t: 'input', el: pendingInput, v: value, sensitive: sensitive(pendingInput) });
      pendingInput = null;
    }, 400);
  }, true);
  document.addEventListener('change', function (e) {
    if (!learning) return;
    var el = e.target;
    if (el && el.tagName === 'SELECT') sendStep({ t: 'select', el: el, v: String(el.value || '') });
  }, true);

  function replayStep(step, credential) {
    if (!step) return 'missing';
    if (step.t === 'navigate') return 'navigate';
    var el = step.s ? document.querySelector(step.s) : null;
    if (!el) return 'missing';
    if (step.t === 'click' || step.t === 'check') {
      try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (_) {}
      if (el.tagName === 'LABEL' && el.control) el = el.control;
      if (el.tagName === 'INPUT' && (el.type === 'checkbox' || el.type === 'radio')) {
        var want = step.t === 'check' ? !!step.checked : !el.checked;
        if (el.checked !== want) el.click();
        else { el.checked = want; el.dispatchEvent(new Event('change', { bubbles: true })); }
        return 'ok';
      }
      if (el.focus) el.focus();
      ['mousedown', 'mouseup', 'click'].forEach(function (tp) {
        el.dispatchEvent(new MouseEvent(tp, { bubbles: true, cancelable: true, view: window }));
      });
      return 'ok';
    }
    if (step.t === 'input') {
      var value = step.sensitive ? (credential || '') : (step.v || '');
      var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      var setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
      if (setter) setter.call(el, value); else el.value = value;
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return 'ok';
    }
    if (step.t === 'select') {
      el.value = step.v;
      el.dispatchEvent(new Event('change', { bubbles: true }));
      return 'ok';
    }
    return 'skip';
  }

  function parseQuota(text) {
    try {
      var unitRe = '([\\d,.]+)\\s*(TiB|GiB|MiB|KiB|TB|GB|MB|KB|B)';
      var factors = { B: 1, KB: 1024, KIB: 1024, MB: 1048576, MIB: 1048576, GB: 1073741824, GIB: 1073741824, TB: 1099511627776, TIB: 1099511627776 };
      function pick(labels) {
        var m = text.match(new RegExp('(?:' + labels + ')\\s*[：:]?\\s*' + unitRe, 'i'));
        if (!m) return null;
        var factor = factors[m[2].toUpperCase()] || 1;
        var value = Number(String(m[1]).replace(/,/g, '')) * factor;
        return Number.isFinite(value) ? value : null;
      }
      var rem = pick('剩余流量|可用流量|剩余');
      var total = pick('总流量|流量总计|总量|套餐流量');
      var used = pick('已使用流量|已用流量|已使用|已用');
      var date = text.match(/(?:到期时间|到期日期|过期时间|过期日期|有效期至|有效期|到期|过期)\s*[：:]?\s*(\d{4}[-\/.年]\d{1,2}[-\/.月]\d{1,2}日?|长期有效|永久有效|已过期)/);
      var expiry = date ? date[1].replace(/[年月.]/g, '/').replace(/日$/, '') : (/长期有效|永久有效/.test(text) ? '长期有效' : (/已过期/.test(text) ? '已过期' : ''));
      var out = { expiresText: expiry, totalGb: 0, usedGb: 0, remainingGb: 0 };
      if (total !== null && used !== null && total > 0) {
        out.totalGb = total / factors.GB;
        out.usedGb = used / factors.GB;
        out.remainingGb = Math.max(0, total - used) / factors.GB;
      } else if (total !== null && rem !== null && total > 0) {
        out.totalGb = total / factors.GB;
        out.remainingGb = Math.max(0, rem) / factors.GB;
        out.usedGb = Math.max(0, total - rem) / factors.GB;
      } else if (rem !== null) {
        out.remainingGb = Math.max(0, rem) / factors.GB;
      } else if (used !== null) {
        out.usedGb = Math.max(0, used) / factors.GB;
      } else {
        var alt = text.match(/已用\s*([\d,.]+)\s*(B|KB|MB|GB|TB)\s*[/／]\s*总(?:计|量)\s*([\d,.]+)\s*(B|KB|MB|GB|TB)/i);
        if (alt) {
          var u = Number(alt[1].replace(/,/g, '')) * (factors[alt[2].toUpperCase()] || 1);
          var t = Number(alt[3].replace(/,/g, '')) * (factors[alt[4].toUpperCase()] || 1);
          if (Number.isFinite(u) && Number.isFinite(t) && t > 0) {
            out.totalGb = t / factors.GB;
            out.usedGb = u / factors.GB;
            out.remainingGb = Math.max(0, t - u) / factors.GB;
          }
        }
      }
      if (!out.expiresText && !out.totalGb && !out.usedGb && !out.remainingGb) return null;
      return out;
    } catch (_) { return null; }
  }

  browser.runtime.onMessage.addListener(function (msg) {
    if (!msg || !msg.cmd) return;
    if (msg.cmd === 'mode') { learning = !!msg.on; return; }
    if (msg.cmd === 'replay') {
      var result = 'ok';
      try { result = replayStep(msg.step || {}, msg.credential || ''); }
      catch (e) { result = 'error:' + (e && e.message ? e.message : 'unknown'); }
      post({ type: 'replay_result', id: msg.id, result: result, url: location.href });
      return;
    }
    if (msg.cmd === 'extract_text') {
      var text = ((document.body && document.body.innerText) || '').slice(0, 16000);
      post({ type: 'page_text', id: msg.id, url: location.href, text: text, quota: parseQuota(text) });
    }
  });

  function tick() {
    post({ type: 'learner_tick', url: location.href, title: document.title, ready: true });
  }
  post({ type: 'learner_ready', url: location.href, title: document.title });
  tick();
  setInterval(tick, 450);
})();
