'use strict';

const MEDIA_RE = /\.(m3u8|mpd|mp4|m4v|webm|mkv|mov|avi|flv|m4a|mp3|aac|ogg|oga|wav|flac|opus)(?:[?#].*)?$/i;
const FILE_RE = /\.(pdf|epub|zip|rar|7z|tar|gz|apk|exe|dmg|iso|torrent|doc|docx|xls|xlsx|ppt|pptx|csv|txt)(?:[?#].*)?$/i;
const SEGMENT_RE = /\.(ts|m4s|aac\?segment|cmfv|cmfa)(?:[?#].*)?$/i;

function classify(details) {
  const url = details && details.url ? String(details.url) : '';
  if (!/^https?:/i.test(url)) return null;
  if (SEGMENT_RE.test(url)) return null;
  if (details.type === 'media' || MEDIA_RE.test(url)) return 'media';
  if (FILE_RE.test(url)) return 'file';
  return null;
}

function report(details) {
  try {
    const kind = classify(details);
    if (!kind) return;
    const message = {
      type: 'resource',
      kind: kind,
      url: details.url,
      requestType: details.type || '',
      tabId: details.tabId || -1,
      time: Date.now()
    };
    const result = browser.runtime.sendNativeMessage('browser', message);
    if (result && typeof result.catch === 'function') result.catch(function () {});
  } catch (_) {}
}

try {
  browser.webRequest.onBeforeRequest.addListener(
    report,
    { urls: ['<all_urls>'], types: ['media', 'object', 'xmlhttprequest', 'other'] }
  );
} catch (_) {}
