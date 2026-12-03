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

    window.AndroidApp = {
        storeUrl: 'https://play.google.com/store/apps/details?id=com.sahaharita.app'
    };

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

    // Yeni pencere: Google Haritalar, WhatsApp vb. kendi uygulamasında açılır
    window.open = function (url) {
        if (url) Android.openExternal(String(url));
        return null;
    };
})();
