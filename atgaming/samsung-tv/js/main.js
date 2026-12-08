/*
 * AT-gaming Samsung TV
 * Shows the HDMI input full screen (TVWindow, drawn behind this page) and the Hebrew subtitles that the
 * AT-gaming phone app sends over the home Wi-Fi. The phone is found automatically and asked once to allow this TV.
 * Written for the TV's older browser engine (Tizen 3 – 6): no optional chaining, no "??".
 */
(function () {
    'use strict';

    var PORT = 47820;
    var SCAN_BATCH = 48;
    var SCAN_TIMEOUT = 1500;
    var POLL_TIMEOUT = 25000;
    var KEY = { LEFT: 37, UP: 38, RIGHT: 39, DOWN: 40, ENTER: 13, BACK: 10009, ESC: 27 };
    // common home networks in Israel (Bezeq / HOT / Partner / Cellcom routers) – used only if the TV's own address is unknown
    var FALLBACK_SUBNETS = ['10.0.0', '192.168.1', '192.168.0', '10.100.102', '192.168.2', '10.0.1'];

    var hasTv = typeof tizen !== 'undefined' && tizen.tvwindow;
    var $ = function (id) { return document.getElementById(id); };

    var state = {
        id: load('at_id') || newId(),
        phone: load('at_phone') || '',
        phoneName: '',
        connected: false,
        seq: -1,
        text: '',
        status: '',
        size: 48,
        bottom: 26,
        boxed: true,
        sizeOffset: parseInt(load('at_size_offset') || '0', 10) || 0,
        hdmi: parseInt(load('at_hdmi') || '0', 10) || 0,
        hdmiList: [1, 2, 3, 4],
        cardPinned: false,
        pillTimer: null
    };
    save('at_id', state.id);

    function load(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
    function save(k, v) { try { localStorage.setItem(k, String(v)); } catch (e) { } }
    function newId() {
        var s = 'tv-';
        for (var i = 0; i < 16; i++) s += Math.floor(Math.random() * 16).toString(16);
        return s;
    }

    function tvName() {
        try {
            if (typeof webapis !== 'undefined' && webapis.productinfo) return 'Samsung ' + webapis.productinfo.getRealModel();
        } catch (e) { }
        return 'Samsung TV';
    }

    // ---------------------------------------------------------------- HTTP

    function get(ip, path, timeout, done) {
        var xhr = new XMLHttpRequest();
        var finished = false;
        function end(code, body) {
            if (finished) return;
            finished = true;
            done(code, body);
        }
        try {
            xhr.open('GET', 'http://' + ip + ':' + PORT + path, true);
            xhr.timeout = timeout;
            xhr.onload = function () {
                var body = null;
                try { body = JSON.parse(xhr.responseText); } catch (e) { }
                end(xhr.status, body);
            };
            xhr.onerror = function () { end(0, null); };
            xhr.ontimeout = function () { end(0, null); };
            xhr.send();
        } catch (e) { end(0, null); }
    }

    function helloPath() {
        return '/hello?id=' + encodeURIComponent(state.id) + '&name=' + encodeURIComponent(tvName());
    }

    // ---------------------------------------------------------------- finding the phone

    function ownAddress() {
        try {
            if (typeof webapis !== 'undefined' && webapis.network) {
                var ip = webapis.network.getIp();
                if (ip && /^\d+\.\d+\.\d+\.\d+$/.test(ip)) return ip;
            }
        } catch (e) { }
        return null;
    }

    function subnets() {
        var ip = ownAddress();
        if (ip) return [ip.split('.').slice(0, 3).join('.')];
        return FALLBACK_SUBNETS.slice();
    }

    /** Tries every address of the network; calls back with the first phone that answers. */
    function scan(done) {
        var list = [];
        subnets().forEach(function (net) {
            for (var i = 1; i < 255; i++) list.push(net + '.' + i);
        });
        var found = false;
        var next = 0;
        function batch() {
            if (found) return;
            if (next >= list.length) { done(null); return; }
            var part = list.slice(next, next + SCAN_BATCH);
            next += SCAN_BATCH;
            var left = part.length;
            part.forEach(function (ip) {
                get(ip, helloPath(), SCAN_TIMEOUT, function (code, body) {
                    if (!found && code === 200 && body && body.app === 'at-gaming') {
                        found = true;
                        done(ip, body);
                    }
                    left--;
                    if (left === 0 && !found) batch();
                });
            });
        }
        batch();
    }

    function connect() {
        setPhone('wait', 'מחפש את הטלפון ברשת…', 'פתח בטלפון את AT-gaming. הטלפון והטלוויזיה צריכים להיות באותה רשת Wi-Fi.');
        // the phone from last time first: no scan needed
        if (state.phone) {
            get(state.phone, helloPath(), SCAN_TIMEOUT, function (code, body) {
                if (code === 200 && body && body.app === 'at-gaming') onFound(state.phone, body);
                else fullScan();
            });
        } else fullScan();
    }

    function fullScan() {
        scan(function (ip, body) {
            if (ip) onFound(ip, body);
            else {
                setPhone('bad', 'הטלפון לא נמצא', 'פתח בטלפון את AT-gaming (באותה רשת Wi-Fi). מנסה שוב…');
                setTimeout(connect, 4000);
            }
        });
    }

    function onFound(ip, body) {
        state.phone = ip;
        state.phoneName = body.phone || 'הטלפון';
        save('at_phone', ip);
        waitApproval(body.status);
    }

    function waitApproval(status) {
        if (status === 'approved') { startPolling(); return; }
        if (status === 'denied') {
            setPhone('bad', state.phoneName + ' דחה את הטלוויזיה', 'בטלפון: הגדרות › לשכוח טלוויזיות מאושרות, ואז לפתוח שוב את האפליקציה כאן.');
            return;
        }
        setPhone('wait', 'ממתין לאישור בטלפון', 'בטלפון הופיעה שאלה "טלוויזיה מבקשת להתחבר" – לחץ אישור (פעם אחת בלבד).');
        setTimeout(function () {
            get(state.phone, helloPath(), 4000, function (code, body) {
                if (code === 200 && body) waitApproval(body.status);
                else connect();
            });
        }, 2000);
    }

    // ---------------------------------------------------------------- subtitles

    var failures = 0;

    function startPolling() {
        state.connected = true;
        failures = 0;
        setPhone('ok', 'מחובר ל-' + state.phoneName, '');
        showPill('ok', 'מחובר ל-' + state.phoneName);
        setTimeout(function () { if (state.connected && !state.cardPinned) hideCard(); }, 3500);
        poll();
    }

    function poll() {
        get(state.phone, '/sub?id=' + encodeURIComponent(state.id) + '&since=' + state.seq, POLL_TIMEOUT, function (code, body) {
            if (code === 200 && body) {
                failures = 0;
                apply(body);
                poll();
            } else if (code === 403) {
                state.connected = false;
                showCard();
                waitApproval(body ? body.status : 'pending');
            } else {
                failures++;
                if (failures >= 3) {
                    state.connected = false;
                    render('');
                    showCard();
                    setPhone('bad', 'החיבור לטלפון נותק', 'מתחבר מחדש…');
                    setTimeout(connect, 2000);
                } else setTimeout(poll, 1000 * failures);
            }
        });
    }

    function apply(body) {
        state.seq = body.seq;
        if (typeof body.size === 'number') state.size = body.size;
        if (typeof body.bottom === 'number') state.bottom = body.bottom;
        if (typeof body.background === 'boolean') state.boxed = body.background;
        if (body.status && body.status !== state.status) {
            state.status = body.status;
            showPill(body.text ? 'ok' : 'wait', body.status);
        }
        render(body.text || '');
    }

    function render(text) {
        state.text = text;
        var el = $('subtitle');
        if (!text) { el.className = 'subtitle hidden'; return; }
        var scale = window.innerHeight / 1080;
        var px = Math.max(20, (state.size + state.sizeOffset) * scale);
        el.style.fontSize = px + 'px';
        el.style.bottom = state.bottom + '%';
        el.textContent = text;
        el.className = 'subtitle' + (state.boxed ? ' boxed' : '');
    }

    // ---------------------------------------------------------------- HDMI picture

    function startVideo() {
        if (!hasTv) {
            document.body.className = 'no-tv';
            setHdmi('bad', 'לא טלוויזיית סמסונג (מצב בדיקה)');
            return;
        }
        try {
            tizen.systeminfo.getPropertyValue('VIDEOSOURCE', function (src) {
                var hdmi = (src.connected || []).filter(function (s) { return s.type === 'HDMI'; })
                    .map(function (s) { return s.number; });
                if (hdmi.length) state.hdmiList = hdmi;
                if (state.hdmiList.indexOf(state.hdmi) < 0) state.hdmi = state.hdmiList[0];
                showHdmi();
            }, function () { if (!state.hdmi) state.hdmi = 1; showHdmi(); });
        } catch (e) {
            if (!state.hdmi) state.hdmi = 1;
            showHdmi();
        }
    }

    function showHdmi() {
        var n = state.hdmi;
        save('at_hdmi', n);
        setHdmi('wait', 'HDMI ' + n + '…');
        try {
            tizen.tvwindow.setSource({ type: 'HDMI', number: n }, function () {
                var rect = ['0px', '0px', window.innerWidth + 'px', window.innerHeight + 'px'];
                tizen.tvwindow.show(function () {
                    setHdmi('ok', 'HDMI ' + n);
                }, function (e) {
                    setHdmi('bad', 'HDMI ' + n + ' – שגיאה בהצגה (' + e.name + ')');
                }, rect, 'MAIN', 'BEHIND');
            }, function (e) {
                setHdmi('bad', 'HDMI ' + n + ' – לא זמין (' + e.name + ')');
            }, 'MAIN');
        } catch (e) {
            setHdmi('bad', 'HDMI ' + n + ' – ' + e.message);
        }
    }

    function changeHdmi(step) {
        var list = state.hdmiList;
        var i = list.indexOf(state.hdmi);
        state.hdmi = list[(i + step + list.length) % list.length];
        showCard();
        if (hasTv) showHdmi();
        else setHdmi('bad', 'HDMI ' + state.hdmi + ' (מצב בדיקה)');
        showPill('ok', 'HDMI ' + state.hdmi);
    }

    // ---------------------------------------------------------------- screen bits

    function setPhone(kind, text, hint) {
        $('phoneDot').className = 'dot ' + kind;
        $('phoneText').textContent = text;
        $('hint').textContent = hint || '';
    }

    function setHdmi(kind, text) {
        $('hdmiDot').className = 'dot ' + kind;
        $('hdmiText').textContent = text;
    }

    function showCard() { $('card').className = 'card'; }
    function hideCard() { $('card').className = 'card hidden'; state.cardPinned = false; }

    function showPill(kind, text) {
        $('pillDot').className = 'dot ' + kind;
        $('pillText').textContent = text;
        $('pill').className = 'pill';
        clearTimeout(state.pillTimer);
        state.pillTimer = setTimeout(function () { $('pill').className = 'pill hidden'; }, 4000);
    }

    function changeSize(step) {
        state.sizeOffset = Math.max(-24, Math.min(48, state.sizeOffset + step));
        save('at_size_offset', state.sizeOffset);
        var shown = state.text || 'כך ייראו הכתוביות';
        render(shown);
        showPill('ok', 'גודל כתוביות ' + (state.size + state.sizeOffset));
        if (!state.text) setTimeout(function () { if (state.text === shown) render(''); }, 2500);
    }

    // ---------------------------------------------------------------- remote control

    function setupKeys() {
        if (hasTv && tizen.tvinputdevice) {
            ['ColorF0Red', 'ColorF1Green', 'ColorF2Yellow', 'ColorF3Blue'].forEach(function (k) {
                try { tizen.tvinputdevice.registerKey(k); } catch (e) { }
            });
        }
        document.addEventListener('keydown', function (e) {
            switch (e.keyCode) {
                case KEY.LEFT: changeHdmi(-1); break;
                case KEY.RIGHT: changeHdmi(1); break;
                case KEY.UP: changeSize(4); break;
                case KEY.DOWN: changeSize(-4); break;
                case KEY.ENTER:
                    if ($('card').className.indexOf('hidden') >= 0) { showCard(); state.cardPinned = true; }
                    else hideCard();
                    break;
                case KEY.BACK:
                case KEY.ESC:
                    exit();
                    break;
                default: return;
            }
            e.preventDefault();
        });
    }

    function exit() {
        try { tizen.tvwindow.hide(function () { }, function () { }, 'MAIN'); } catch (e) { }
        try { tizen.application.getCurrentApplication().exit(); } catch (e) { }
    }

    function keepAwake() {
        try {
            webapis.appcommon.setScreenSaver(webapis.appcommon.AppCommonScreenSaverState.SCREEN_SAVER_OFF,
                function () { }, function () { });
        } catch (e) { }
    }

    document.addEventListener('visibilitychange', function () {
        if (!document.hidden && hasTv) showHdmi();
    });
    window.addEventListener('resize', function () { render(state.text); });

    setupKeys();
    keepAwake();
    startVideo();
    connect();
})();
