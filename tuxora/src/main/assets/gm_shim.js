// TUXORA userscript runtime: Tampermonkey-compatible GM_* API.
// Loaded once per page before the custom scripts. Each script gets its own
// GM_* functions (own storage namespace, own GM_info) as function parameters.
(function () {
    'use strict';
    if (window.__tmGM) return;

    // termux_shim.js (if loaded just before us) provides GM_xmlhttpRequest -> TermuxBridge
    // for http://localhost:5000/*. Keep a reference; everything else goes through fetch().
    var TERMUX_BASE = 'http://localhost:5000';
    var termuxXhr = (typeof window.GM_xmlhttpRequest === 'function') ? window.GM_xmlhttpRequest : null;

    function safeStorage() {
        try { return window.localStorage; } catch (e) { return null; }
    }

    function fetchXhr(o) {
        o = o || {};
        var ctrl = (typeof AbortController !== 'undefined') ? new AbortController() : null;
        var method = (o.method || 'GET').toUpperCase();
        var init = {
            method: method,
            headers: o.headers || {},
            credentials: o.anonymous ? 'omit' : 'include',
            redirect: 'follow'
        };
        if (o.data != null && method !== 'GET' && method !== 'HEAD') init.body = o.data;
        if (ctrl) init.signal = ctrl.signal;

        var finished = false;
        var timer = null;

        function done(fn, arg) {
            if (finished) return;
            finished = true;
            if (timer) clearTimeout(timer);
            try { if (fn) fn(arg); } catch (e) { console.error(e); }
            try { if (o.onloadend) o.onloadend(arg); } catch (e2) { console.error(e2); }
        }

        if (o.timeout > 0) {
            timer = setTimeout(function () {
                if (ctrl) ctrl.abort();
                done(o.ontimeout, { status: 0, readyState: 4, responseText: '', context: o.context });
            }, o.timeout);
        }

        fetch(o.url, init).then(function (r) {
            var hdr = '';
            try { r.headers.forEach(function (v, k) { hdr += k + ': ' + v + '\r\n'; }); } catch (e) {}
            var rt = o.responseType || '';
            var base = {
                status: r.status, statusText: r.statusText, readyState: 4,
                responseHeaders: hdr, finalUrl: r.url, context: o.context
            };
            if (rt === 'arraybuffer' || rt === 'blob') {
                var clone = r.clone();
                return (rt === 'blob' ? clone.blob() : clone.arrayBuffer()).then(function (body) {
                    base.response = body;
                    base.responseText = '';
                    done(o.onload, base);
                });
            }
            return r.text().then(function (text) {
                base.responseText = text;
                if (rt === 'json') {
                    try { base.response = JSON.parse(text); } catch (e) { base.response = null; }
                } else {
                    base.response = text;
                }
                try { if (o.onreadystatechange) o.onreadystatechange(base); } catch (e) {}
                done(o.onload, base);
            });
        }).catch(function (err) {
            done(o.onerror, { status: 0, readyState: 4, responseText: '', error: String(err), context: o.context });
        });

        return {
            abort: function () {
                if (ctrl) ctrl.abort();
                done(o.onabort, { status: 0, readyState: 4, responseText: '', context: o.context });
            }
        };
    }

    function xhr(o) {
        var url = (o && o.url) || '';
        if (termuxXhr && url.indexOf(TERMUX_BASE) === 0) return termuxXhr(o);
        return fetchXhr(o);
    }

    function create(info) {
        var s = (info && info.script) || {};
        var prefix = '__gm_' + (s.namespace || '') + '_' + (s.name || '') + '_';

        function GM_getValue(name, def) {
            var st = safeStorage();
            if (!st) return def;
            var v = st.getItem(prefix + name);
            if (v === null) return def;
            try { return JSON.parse(v); } catch (e) { return v; }
        }
        function GM_setValue(name, val) {
            var st = safeStorage();
            if (!st) return;
            if (val === undefined) { st.removeItem(prefix + name); return; }
            try { st.setItem(prefix + name, JSON.stringify(val)); } catch (e) {}
        }
        function GM_deleteValue(name) {
            var st = safeStorage();
            if (st) st.removeItem(prefix + name);
        }
        function GM_listValues() {
            var st = safeStorage();
            var out = [];
            if (!st) return out;
            for (var i = 0; i < st.length; i++) {
                var k = st.key(i);
                if (k && k.indexOf(prefix) === 0) out.push(k.substring(prefix.length));
            }
            return out;
        }
        function GM_addStyle(css) {
            var el = document.createElement('style');
            el.textContent = css;
            (document.head || document.documentElement).appendChild(el);
            return el;
        }
        function GM_log() {
            try { console.log.apply(console, arguments); } catch (e) {}
        }
        var menuId = 0;
        function GM_registerMenuCommand(name, fn) {
            window.__tmMenuCommands = window.__tmMenuCommands || [];
            window.__tmMenuCommands.push({ id: ++menuId, name: name, fn: fn });
            return menuId;
        }
        function GM_setClipboard(text) {
            try {
                if (navigator.clipboard && navigator.clipboard.writeText) {
                    navigator.clipboard.writeText(String(text));
                    return;
                }
            } catch (e) {}
            var ta = document.createElement('textarea');
            ta.value = String(text);
            ta.style.cssText = 'position:fixed;top:0;left:0;opacity:0;';
            document.body.appendChild(ta);
            ta.select();
            try { document.execCommand('copy'); } catch (e2) {}
            ta.remove();
        }
        function GM_openInTab(url) {
            return window.open(url, '_blank');
        }

        var GM = {
            info: info,
            getValue: function (n, d) { return Promise.resolve(GM_getValue(n, d)); },
            setValue: function (n, v) { GM_setValue(n, v); return Promise.resolve(); },
            deleteValue: function (n) { GM_deleteValue(n); return Promise.resolve(); },
            listValues: function () { return Promise.resolve(GM_listValues()); },
            addStyle: function (c) { return Promise.resolve(GM_addStyle(c)); },
            log: GM_log,
            registerMenuCommand: GM_registerMenuCommand,
            setClipboard: function (t) { GM_setClipboard(t); return Promise.resolve(); },
            openInTab: GM_openInTab,
            xmlHttpRequest: function (o) {
                return new Promise(function (resolve, reject) {
                    var req = {};
                    for (var k in o) { if (Object.prototype.hasOwnProperty.call(o, k)) req[k] = o[k]; }
                    req.onload = function (r) { resolve(r); };
                    req.onerror = function (r) { reject(r); };
                    req.ontimeout = function (r) { reject(r); };
                    xhr(req);
                });
            }
        };

        return [window, info, GM_getValue, GM_setValue, GM_deleteValue, GM_listValues, GM_addStyle,
                GM_log, GM_registerMenuCommand, GM_setClipboard, GM_openInTab, xhr, GM];
    }

    window.__tmGM = {
        run: function (info, fn) {
            return fn.apply(window, create(info));
        }
    };
})();
