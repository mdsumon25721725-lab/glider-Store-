# GitHub Actions দিয়ে Glider Store APK বিল্ড গাইড

এই রিপোজিটরিতে `.github/workflows/build-apk.yml` যুক্ত করা হয়েছে। গিটহাবে পুশ করলেই স্বয়ংক্রিয়ভাবে APK তৈরি হবে।

## ১. Debug APK বিল্ড (কোনো অতিরিক্ত সেটিং ছাড়াই)
1. নিচের **GitHub** বাটন ব্যবহার করে প্রোজেক্টটি আপনার GitHub রিপোজিটরিতে পুশ করুন।
2. GitHub-এ **Actions** ট্যাবে যান → **Build Glider Store APK** ওয়ার্কফ্লো সিলেক্ট করুন।
3. বিল্ড শেষ হলে **Artifacts** থেকে `glider-store-debug-apk` ডাউনলোড করে আনজিপ করুন। ভেতরে ইনস্টলযোগ্য `app-debug.apk` পাবেন।

> নোট: `debug.keystore.base64` থেকে অটোমেটিক `debug.keystore` তৈরি হয়, তাই Firebase-এ রেজিস্টার করা SHA-1 ফিঙ্গারপ্রিন্ট ম্যাচ করবে।

## ২. Signed Release APK বিল্ড (ঐচ্ছিক)
Release APK বানাতে GitHub রিপোজিটরির **Settings → Secrets and variables → Actions**-এ নিচের সিক্রেটগুলো যুক্ত করুন:
- `RELEASE_KEYSTORE_BASE64`: আপনার আপলোড কীস্টোর (`.jks`, key alias: `upload`) এর Base64 টেক্সট।
- `STORE_PASSWORD`: কীস্টোর পাসওয়ার্ড।
- `KEY_PASSWORD`: কী পাসওয়ার্ড।

এরপর `main` ব্রাঞ্চে পুশ বা **Actions → Run workflow** চাপলে `glider-store-release-apk` আর্টিফ্যাক্ট তৈরি হবে।

## ৩. ঐচ্ছিক ব্যাকএন্ড কনফিগ সিক্রেট
- `GLIDER_FUNCTIONS_BASE_URL`: আপনার Cloud Functions রিজিয়ন/ডোমেইন `us-central1` ছাড়া অন্য হলে এখানে সেট করুন।
- `GOOGLE_SERVICES_JSON_BASE64`: চাইলে রিপোজিটরির ফাইলের বদলে সিক্রেট থেকে `app/google-services.json` দিতে পারবেন।
