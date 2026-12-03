# GeoDash Pro (Android)

Saha ekibi yönetim uygulaması. Web sürümü (`app/src/main/assets/index.html`) Android içinde çalışır;
`android-bridge.js` dosya kaydetme, paylaşma, kamera, konum ve harici bağlantıları telefona bağlar.

Her `main` güncellemesinde GitHub Actions derler ve **Releases** bölümüne koyar:
- `geodash-pro-test-N.apk`: telefona kurup denemek için
- `geodash-pro-N.aab`: Google Play Console'a yüklemek için

İmza için Secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
