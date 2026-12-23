function (TOKEN) {
    var bridge = window.NinjaHttp;
    var nativeFetch = window.fetch;
    var cb = '__usnet_' + Math.random().toString(36).slice(2);
    var pending = {}, seq = 0;

    Object.defineProperty(window, cb, { value: function (r) {
        var p = pending[r.id];
        if (p) { delete pending[r.id]; p(r); }
    } });

    function bytes(b64) {
        var s = atob(b64 || ''), a = new Uint8Array(s.length);
        for (var i = 0; i < s.length; i++) a[i] = s.charCodeAt(i);
        return a.buffer;
    }

    function xhr(o) {
        var id = String(++seq), finished = false, timer = null;
        function done(name, r) {
            if (finished) return;
            finished = true;
            delete pending[id];
            if (timer) clearTimeout(timer);
            r.readyState = 4;
            r.context = o.context;
            try { if (name === 'onload' && o.onreadystatechange) o.onreadystatechange(r); } catch (e) { console.error(e); }
            try { if (o[name]) o[name](r); } catch (e1) { console.error(e1); }
            try { if (o.onloadend) o.onloadend(r); } catch (e2) { console.error(e2); }
        }
        function failed(msg) { done('onerror', { status: 0, responseText: '', error: msg }); }

        var type = o.responseType || '';
        pending[id] = function (n) {
            if (n.error) {
                console.error('[UserScript] ' + o.url + ': ' + n.error);
                if (n.timedOut) done('ontimeout', { status: 0, responseText: '', error: n.error });
                else failed(n.error);
                return;
            }
            var r = { status: n.status, statusText: n.statusText, responseHeaders: n.headers,
                      finalUrl: n.finalUrl, responseText: n.text || '' };
            if (type === 'arraybuffer') r.response = bytes(n.base64);
            else if (type === 'blob') r.response = new Blob([bytes(n.base64)]);
            else if (type === 'json') { try { r.response = JSON.parse(r.responseText); } catch (e) { r.response = null; } }
            else r.response = r.responseText;
            done('onload', r);
        };

        setTimeout(function () {
            try {
                var data = o.data == null ? null : String(o.data);
                var headers = {}, k;
                for (k in (o.headers || {})) headers[k] = String(o.headers[k]);
                if (typeof URLSearchParams !== 'undefined' && o.data instanceof URLSearchParams
                        && !headers['Content-Type'] && !headers['content-type']) {
                    headers['Content-Type'] = 'application/x-www-form-urlencoded';
                }
                if (o.data && typeof o.data === 'object' &&
                        !(typeof URLSearchParams !== 'undefined' && o.data instanceof URLSearchParams)) {
                    failed('data string hona chahiye (JSON.stringify use karo)');
                    return;
                }
                if (o.timeout > 0) {
                    timer = setTimeout(function () {
                        done('ontimeout', { status: 0, responseText: '' });
                    }, o.timeout);
                }
                var ok = bridge.request(TOKEN, JSON.stringify({
                    id: id, cb: cb, method: o.method || 'GET',
                    url: new URL(o.url, location.href).href,
                    headers: headers, data: data, timeout: o.timeout || 0,
                    anonymous: !!o.anonymous,
                    binary: type === 'arraybuffer' || type === 'blob'
                }));
                if (!ok) failed('bridge token expired, page reload karo');
            } catch (e) { failed(String(e)); }
        }, 0);

        return { abort: function () { done('onabort', { status: 0, responseText: '' }); } };
    }

    function promiseXhr(o) {
        return new Promise(function (resolve, reject) {
            var req = {}, k;
            for (k in o) req[k] = o[k];
            req.onload = resolve;
            req.onerror = req.ontimeout = req.onabort = reject;
            xhr(req);
        });
    }

    // fetch() ke liye: sirf localhost ya @connect wale hosts native se jaate hain.
    function isNativeHost(url, connects) {
        try {
            var u = new URL(url, location.href), h = u.hostname;
            if (u.origin === location.origin) return false;
            if (h === 'localhost' || h === '127.0.0.1' || h === '[::1]') return true;
            return connects.some(function (c) {
                return c === '*' || h === c || h.slice(-c.length - 1) === '.' + c;
            });
        } catch (e) { return false; }
    }

    function fetchFor(connects) {
        return function (input, init) {
            var url = (input && input.url) || String(input);
            if (!isNativeHost(url, connects)) return nativeFetch.apply(window, arguments);
            init = init || {};
            var headers = {};
            new Headers(init.headers || (input && input.headers) || {}).forEach(function (v, k) { headers[k] = v; });
            return promiseXhr({
                url: url, method: init.method || (input && input.method) || 'GET',
                headers: headers, data: init.body, responseType: 'arraybuffer',
                anonymous: init.credentials === 'omit'
            }).then(function (r) {
                var h = new Headers();
                (r.responseHeaders || '').split('\r\n').forEach(function (line) {
                    var i = line.indexOf(':');
                    if (i > 0) { try { h.append(line.slice(0, i), line.slice(i + 1).trim()); } catch (e) {} }
                });
                var empty = r.status === 204 || r.status === 205 || r.status === 304;
                return new Response(empty ? null : r.response, { status: r.status, statusText: r.statusText, headers: h });
            }, function (r) { throw new TypeError('Failed to fetch: ' + (r.error || url)); });
        };
    }

    return { xhr: xhr, gmXhr: promiseXhr, fetchFor: fetchFor };
}
