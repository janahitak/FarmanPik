# فرمان‌پیک (FarmanPik) — نسخهٔ 0.1.5

اپلیکیشن اندرویدی کاملاً آفلاین بازی چهارنفرهٔ (۲ به ۲) **فرمان‌پیک** (حکم پیک) روی هات‌اسپات وای‌فای اندروید، با دو حالت رابط کاربری هم‌زمان: **حالت عادی** و **حالت بینایی** (پرتباین + راهنمای صوتی فارسی با ۹۳ فایل MP3 داخلی و فونت آفلاین وزیرمتن).

## تغییرات نسخهٔ 0.1.5 (versionCode = 10)
- **ارتقای Android Gradle Plugin به `8.6.1`:** حداقل نسخهٔ رسمی توصیه‌شده برای `compileSdk = 35` و `targetSdk = 35` (سازگار با Gradle `8.7`).
- **حذف `splits.abi` روی پروژهٔ خالص کاتلین:** چون پروژه هیچ کتابخانهٔ Native (`.so`) ندارد، ساخت یک فایل واحد و استاندارد **Universal Release APK** (`app-release.apk`) جایگزین splitهای تکراری با `versionCode` مشترک شد تا روی تمام پردازنده‌ها (`arm64-v8a`، `armeabi-v7a`، `x86_64`) بدون خطای متادیتای ABI نصب شود.
- **سخت‌گیری امضای Release و بسته‌بندی منابع:** فعال‌سازی صریح `enableV1Signing`، `enableV2Signing` و `enableV3Signing`، هماهنگ‌سازی رمز کلید PKCS12 (`KEY_PASSWORD == KEYSTORE_PASSWORD`) و تعریف صریح `androidResources { noCompress += listOf("mp3", "ttf") }`.
- **گیت‌های اجباری قابلیت نصب در CI (`.github/workflows/build-apk.yml`):** شکستن خودکار بیلد در صورت خطا در `zipalign -c -v 4`، تأیید `apksigner verify` (امضای v2 و v3 + اثر انگشت SHA-256 کلید رسمی)، `aapt2 dump badging`، بررسی نبود `android:testOnly` در مانیفست ادغام‌شده و بررسی فشرده‌نشدن (`Stored`) فایل `resources.arsc`.
- **همگام‌سازی اصلاح تست واحد `HokmGameEngineTest`:** مقداردهی `teamClearedMandatoryEight` در تست تساوی ۵۴+ برای عبور کامل هر ۱۵ تست در اولین اجرا.

## ساخت و امضای نسخهٔ Release در GitHub Actions
کلید امضای رسمی پروژه در پوشهٔ محلی `_local_signing/` قرار دارد (توسط `.gitignore` از گیت حذف شده است). چهار Secret زیر در مخزن مورد نیاز است:
- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD` (در فایل PKCS12 برابر با `KEYSTORE_PASSWORD`)
