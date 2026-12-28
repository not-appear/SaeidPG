# چطور SaeidPG را آپدیت کنیم

این ریپو کپی عمومی PattNG است با یک لایه از تغییرات SaeidPG (شاخه `saeidpg`):

- نام نمایشی SaeidPG، آیکون سپر سبز و طراحی AMOLED Emerald
- شناسه نصب جدا: `com.saeid.saeidpg`
- آپدیتر داخلی متصل به `not-appear/SaeidPG` (عمومی، بدون احراز هویت)
- بسته‌های ویژگی‌ها (اشتراک/آپدیتر، مسیریابی ایران، بکاپ رمزگذاری‌شده، دسته‌بندی/علاقه‌مندی، عیب‌یابی/انتخاب هوشمند/تست سرعت) و محافظت در برابر نشت IP و DNS

## روند آپدیت (هر وقت PattNG نسخه تازه داد)

```bash
git fetch upstream            # upstream = github.com/patterniha/PattNG
git checkout saeidpg
git merge upstream/master     # لایه تغییرات روی نسخه تازه می‌نشیند
git push origin saeidpg
```

بعد بیلد `:app:assemblePlaystoreRelease -PABI_FILTERS=arm64-v8a` را بگیرید و APK را
روی نسخهٔ قبلی نصب کنید؛ چون امضا و شناسه ثابت‌اند، تنظیمات و کانفیگ‌ها سر جایشان می‌مانند.

اگر موقع merge تداخلی پیش آمد، معمولاً فقط در همین چند فایل است:
`V2rayNG/app/build.gradle.kts`، `res/values*/strings.xml`، `res/xml/shortcuts.xml`،
`Utils.kt`، `Theme.kt`، `MainServerPager.kt`، `MainGroupTab.kt`، `MainTopBar.kt`،
`SettingsActivity.kt`، `CoreConfigManager.kt`، `CoreVpnService.kt`، آیکن‌ها.
(فایل‌های `.github/workflows/*` را تغییر ندهید.)

## تست‌ها

```bash
JAVA_HOME=/workspace/.toolchain/jdk-17.0.21.1+2 GRADLE_USER_HOME=/workspace/.gradle-home \
  ./gradlew :app:testPlaystoreDebugUnitTest --offline
```

تست‌های `DnsLeakConfigTest`، `VpnLeakGuardTest`، `DiagnosticsLeakTest` و `SaeidNgLogicTest`
قفل‌های نشت DNS/IP و امتیازدهی انتخاب هوشمند را نگه می‌دارند.
