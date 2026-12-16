# Doc Scan Master

CamScanner ধাঁচের Android ডকুমেন্ট স্ক্যানার। সব কাজ ফোনেই হয়, ইন্টারনেট লাগে না।

## ফিচার
- ক্যামেরা স্ক্যান: লাইভ বর্ডার ডিটেকশন, একক / ব্যাচ / আইডি কার্ড / বই / OCR মোড
- প্রতিটি ছবির পর বর্ডার ঠিক করার স্ক্রিন (ম্যাগনিফায়ারসহ)
- ৮টি ফিল্টার, উজ্জ্বলতা, কনট্রাস্ট, রোটেট
- ফোল্ডার, সার্চ (OCR লেখাসহ), ফেভারিট, সর্ট, গ্রিড/লিস্ট, রিসাইকেল বিন
- সই, কলম, হাইলাইট, মুছা, ঢাকা (redact), লেখা যোগ, ওয়াটারমার্ক
- OCR (বাংলা + ইংরেজি, অফলাইন), TXT ও Word এক্সপোর্ট
- PDF (A4/Legal/Letter, পাসওয়ার্ড), JPG, লম্বা ছবি, প্রিন্ট
- PDF ইমপোর্ট, জোড়া, ভাগ, ছোট করা, লক, আনলক, PDF থেকে ছবি
- পাসপোর্ট ছবি (A4-এ ৮ কপি), QR স্ক্যান ও তৈরি
- PIN অ্যাপ লক, ZIP ব্যাকআপ/রিস্টোর, বাংলা/ইংরেজি, ডার্ক মোড

## বিল্ড
Android Studio দিয়ে খুলুন, অথবা: `./gradlew assembleRelease`

Play Store-এর জন্য নিজের upload key বানিয়ে প্রজেক্টের রুটে `keystore.properties` রাখুন
(`storeFile`, `storePassword`, `keyAlias`, `keyPassword`), তারপর `./gradlew bundleRelease`।
এই ফাইল বা key কখনো গিটহাবে তুলবেন না।

## প্রযুক্তি
Kotlin, Jetpack Compose, CameraX, OpenCV, Tesseract4Android, PdfBox-Android, ZXing। minSdk 26, targetSdk 36।
