/*
 * GeoDash Pro - Android köprüsü
 * Sayfadaki web özelliklerini telefonun gerçek özelliklerine bağlar:
 *  - Dosya indirme (yedek, Excel, rapor, evrak)  -> İndirilenler/GeoDash klasörüne kaydeder
 *  - navigator.share (PDF, evrak, rapor)          -> Android paylaşım menüsü (WhatsApp, e-posta...)
 *  - window.open (Google Haritalar, WhatsApp)     -> ilgili uygulamayı açar
 *  - Uygulama içinde "ana ekrana yükle" uyarıları gizlenir
 */
(function () {
    if (!window.Android) return;

    var lastReminders = null, lastContacts = null;
    var STATUS_TR = { alindi: 'Alındı', ziyaret: 'Ziyaret edildi', bekliyor: 'Bekliyor', istemiyor: 'İstemiyor', 'default': 'Belirsiz' };
    window.AndroidApp = {

        /* Arayanı tanı: numaralı kayıtların kısa özetini telefona verir (yalnızca bu cihazda saklanır). */
        syncContacts: function (records) {
            try {
                var list = [];
                (records || []).forEach(function (r) {
                    var nums = [];
                    [r.mobil, r.tel].forEach(function (n) {
                        var d = String(n || '').replace(/\D/g, '');
                        if (d.length >= 10 && nums.indexOf(d.slice(-10)) < 0) nums.push(d.slice(-10));
                    });
                    if (!nums.length) return;
                    var notes = (r.noteLog || []).slice().sort(function (a, b) { return (b.date || '').localeCompare(a.date || ''); });
                    var f = r.followUp;
                    list.push({
                        n: nums, u: r._uid, t: r.unvan || '', i: r.id || '', s: STATUS_TR[r.status] || '',
                        l: [r.ilce, r.adres].filter(Boolean).join(' - '),
                        o: notes.length ? String(notes[0].text || '').slice(0, 160) : '',
                        f: f && f.date ? ((f.type === 'ara' ? 'Arama ' : 'Ziyaret ') + f.date.split('-').reverse().join('.') + ' ' + (f.time || '')).trim() : ''
                    });
                });
                var json = JSON.stringify(list);
                if (json === lastContacts) return;
                lastContacts = json;
                Android.setContacts(json);
            } catch (e) { console.warn('Arayan listesi güncellenemedi', e); }
        },

        /* ----- Telefonlar arası eşitleme ----- */
        provideSnapshot: function () {
            try { Android.syncSnapshot(window.GeoDashPro.syncSnapshot()); }
            catch (e) { Android.syncFailed(String(e && e.message || e)); }
        },
        onPeerData: function () {
            fetch('/sync/peer.json?t=' + Date.now(), { cache: 'no-store' })
                .then(function (r) { if (!r.ok) throw new Error('veri okunamadı (' + r.status + ')'); return r.json(); })
                .then(function (data) { Android.syncMerged(JSON.stringify(window.GeoDashPro.syncMerge(data))); })
                .catch(function (e) { Android.syncFailed(String(e && e.message || e)); });
        },
        refreshSync: function () {
            var card = document.getElementById('syncCard');
            if (!card) return;
            card.style.display = '';
            var info = {};
            try { info = JSON.parse(Android.syncInfo()); } catch (e) {}
            document.getElementById('syncCodeState').textContent = info.hasCode
                ? 'Ayarlandı. Diğer telefonda da aynı kod olmalı.'
                : 'Henüz yok. İlk eşitlemede sorulur; iki telefona da aynı kodu yazın.';
            document.getElementById('syncLast').textContent = info.last
                ? new Date(info.last).toLocaleString('tr-TR', { day: '2-digit', month: 'short', hour: '2-digit', minute: '2-digit' })
                : 'Henüz yok';
        },

        /* Ayarlar'daki "Arayanı tanı" satırını günceller */
        refreshCallerId: function () {
            var row = document.getElementById('callerIdRow');
            if (!row) return;
            row.style.display = '';
            var st = Android.callerIdState();
            var txt = document.getElementById('callerIdState'), btn = document.getElementById('btnCallerId');
            if (st === 'on') {
                txt.textContent = 'Açık: listedeki bir numara aradığında müşterinin bilgileri bildirimle gelir.';
                btn.style.display = 'none';
            } else if (st === 'unsupported') {
                txt.textContent = 'Bu telefonda kullanılamıyor (Android 10 ve üzeri gerekir).';
                btn.style.display = 'none';
            } else {
                txt.textContent = 'Kapalı. Açınca, rehberde kayıtlı olmayan ama listenizde olan numara aradığında kim olduğu bildirimle gösterilir.';
                btn.style.display = '';
            }
            var orow = document.getElementById('overlayRow');
            if (orow) {
                orow.style.display = st === 'unsupported' ? 'none' : '';
                var on = Android.overlayState() === 'on';
                document.getElementById('overlayState').textContent = on
                    ? 'Açık: arama gelince müşteri kartı ekranın üstünde açılır. "Dene" ile görün.'
                    : 'Kapalı: şu an yalnızca bildirim gelir. Açınca müşteri kartı arama ekranının üstünde görünür.';
                document.getElementById('overlayLbl').textContent = on ? 'Dene' : 'Aç';
            }
        },

        storeUrl: 'https://play.google.com/store/apps/details?id=com.sahaharita.app',

        /*
         * Takip (arama / ziyaret) hatırlatmalarını telefona kurar.
         *  - Saati olan her takip: tam o saatte bildirim
         *  - Takip olan her gün: sabah 08:30'da günün özeti
         * Ayarlar'da "Hatırlatıcılar" kapalıysa hepsi iptal edilir.
         */
        syncReminders: function (records, settings) {
            this.syncContacts(records);
            try {
                var list = [], now = Date.now(), byDay = {};
                if (settings && settings.reminders) {
                    (records || []).forEach(function (r) {
                        var f = r.followUp;
                        if (!f || !f.date) return;
                        (byDay[f.date] = byDay[f.date] || []).push(r);
                        if (!f.time) return;
                        var at = new Date(f.date + 'T' + f.time + ':00').getTime();
                        if (!(at > now)) return;
                        var ara = f.type === 'ara';
                        list.push({
                            key: 'fu_' + r._uid, at: at, uid: r._uid,
                            title: (ara ? '📞 Arama zamanı · ' : '📍 Ziyaret zamanı · ') + f.time,
                            text: (r.unvan || 'Kayıt') + (r.ilce || r.adres ? ' · ' + [r.ilce, r.adres].filter(Boolean).join(' - ') : '')
                        });
                    });
                    Object.keys(byDay).forEach(function (d) {
                        var at = new Date(d + 'T08:30:00').getTime();
                        if (!(at > now)) return;
                        var items = byDay[d];
                        var calls = items.filter(function (r) { return r.followUp.type === 'ara'; }).length;
                        list.push({
                            key: 'day_' + d, at: at, uid: '',
                            title: 'Bugün ' + items.length + ' takibiniz var',
                            text: (items.length - calls) + ' ziyaret, ' + calls + ' arama · ' +
                                items.slice(0, 3).map(function (r) { return r.unvan; }).join(', ') + (items.length > 3 ? '...' : '')
                        });
                    });
                }
                list.sort(function (a, b) { return a.at - b.at; });
                list = list.slice(0, 300);
                var json = JSON.stringify(list);
                if (json === lastReminders) return;
                lastReminders = json;
                Android.setReminders(json);
            } catch (e) { console.warn('Hatırlatmalar kurulamadı', e); }
        }
    };

    // WebView'deki klasör seçici çalışmıyor: gizle, sayfa Android klasör seçicisini kullansın
    try { Object.defineProperty(window, 'showDirectoryPicker', { value: undefined, configurable: true, writable: true }); } catch (e) {}
    try { window.showDirectoryPicker = undefined; } catch (e) {}

    // Uygulama zaten "yüklü": PWA yükleme düğmeleri ve iPhone bandı görünmesin
    try { Object.defineProperty(navigator, 'standalone', { get: function () { return true; }, configurable: true }); } catch (e) {}

    function blobToBase64(blob) {
        return new Promise(function (resolve, reject) {
            var r = new FileReader();
            r.onload = function () { var s = String(r.result); resolve(s.substring(s.indexOf(',') + 1)); };
            r.onerror = function () { reject(r.error); };
            r.readAsDataURL(blob);
        });
    }

    function saveFromUrl(url, name) {
        fetch(url).then(function (res) { return res.blob(); }).then(function (blob) {
            return blobToBase64(blob).then(function (b64) {
                Android.saveFile(name || 'dosya', blob.type || '', b64);
            });
        }).catch(function (e) {
            console.error('Dosya kaydedilemedi', e);
            Android.toast('Dosya kaydedilemedi');
        });
    }

    // <a download href="blob:..."> tıklamaları (yedek, Excel, rapor, evrak)
    var originalClick = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
        var href = this.href || '';
        if (this.hasAttribute('download') && (href.indexOf('blob:') === 0 || href.indexOf('data:') === 0)) {
            saveFromUrl(href, this.getAttribute('download'));
            return;
        }
        return originalClick.apply(this, arguments);
    };
    document.addEventListener('click', function (e) {
        var a = e.target && e.target.closest ? e.target.closest('a[download]') : null;
        if (a && /^(blob|data):/.test(a.href)) { e.preventDefault(); a.click(); }
    }, true);

    // Paylaşım: dosyalar Android paylaşım menüsüyle gönderilir
    function share(data) {
        data = data || {};
        var files = Array.prototype.slice.call(data.files || []);
        return Promise.all(files.map(function (f) {
            return blobToBase64(f).then(function (b64) {
                return { name: f.name || 'dosya', mime: f.type || '', b64: b64 };
            });
        })).then(function (list) {
            Android.share(JSON.stringify({
                title: data.title || '', text: data.text || '', url: data.url || '', files: list
            }));
        });
    }
    try {
        Object.defineProperty(navigator, 'share', { value: share, configurable: true });
        Object.defineProperty(navigator, 'canShare', { value: function () { return true; }, configurable: true });
    } catch (e) {
        navigator.share = share;
        navigator.canShare = function () { return true; };
    }

    document.addEventListener('DOMContentLoaded', function () {
        var btn = document.getElementById('btnCallerId');
        if (btn) btn.onclick = function () { Android.requestCallerId(); };
        var ob = document.getElementById('btnOverlay');
        if (ob) ob.onclick = function () {
            if (Android.overlayState() === 'on') Android.previewCallerId(); else Android.requestOverlay();
        };
        window.AndroidApp.refreshCallerId();
        var sb = document.getElementById('btnSync');
        if (sb) sb.onclick = function () { Android.startSync(); };
        var sc = document.getElementById('btnSyncCode');
        if (sc) sc.onclick = function () { Android.changeSyncCode(); };
        window.AndroidApp.refreshSync();
    });
    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) window.AndroidApp.refreshCallerId();
    });

    // Yeni pencere: Google Haritalar, WhatsApp vb. kendi uygulamasında açılır
    window.open = function (url) {
        if (url) Android.openExternal(String(url));
        return null;
    };
})();
