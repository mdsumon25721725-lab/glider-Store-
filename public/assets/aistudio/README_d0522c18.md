# Glider Mail (`@glider.top`)

Real-time Custom `@glider.top` Email Inbox, 6-Digit OTP Verification Hub, Developer App Token Manager, and Connected Apps Launcher built with Kotlin, Jetpack Compose, Material Design 3, Google Sign-In, and Cloud Firestore.

## Developer Apps & API Token (অন্য অ্যাপ কানেক্ট করার নিয়ম)

1. অ্যাপের **Security → Developer Apps & API Tokens → Create App & Generate Token** এ যান।
2. যেকোনো নতুন অ্যাপের নাম দিলে একটি ইউনিক **`App ID`** ও **`gld_live_...` Secret API Token** তৈরি হবে।
3. টোকেনটি শুধু একবার দেখানো হয় এবং ডাটাবেসে SHA-256 হ্যাশ হিসেবে নিরাপদ থাকে—তাই তখনই কপি করে রাখুন (চাইলে **Rotate** করে নতুন টোকেনও বানাতে পারবেন)।
4. অ্যাপের ভেতর থেকেই **Test** বাটনে ক্লিক করে ওই টোকেন দিয়ে যেকোনো `@glider.top` ইনবক্সে রিয়েল-টাইম ৬-ডিজিট OTP পাঠিয়ে টেস্ট করা যাবে!
5. বাইরের আলাদা অ্যাপ থেকে সরাসরি REST API দিয়ে OTP পাঠাতে ও ভেরিফাই করতে **`functions/`** ফোল্ডারের Cloud Function ডিপ্লয় করুন:
   ```bash
   cd functions && npm install
   firebase deploy --only functions
   ```
   এরপর `cURL`, `Kotlin`, বা `JS` স্নিপেট কপি করে আপনার অন্য অ্যাপে বসিয়ে দিন।

## GitHub Actions দিয়ে ১ ক্লিকে APK বিল্ড

1. এই প্রজেক্টটি **GitHub** বাটন দিয়ে GitHub-এ পুশ করুন।
2. GitHub রিপোজিটরির **Actions → Build Glider Mail APK** ওপেন করে **Run workflow** চাপুন (পুশ করলেই অটো-বিল্ডও শুরু হয়)।
3. বিল্ড শেষ হলে **Artifacts → Glider-Mail-Debug-APK** থেকে `app-debug.apk` ডাউনলোড করুন।
4. **Google Sign-In ও রিয়েল-টাইম Cloud Sync** চালু রাখতে GitHub রিপোজিটরির **Settings → Secrets and variables → Actions → New repository secret**-এ **`GOOGLE_SERVICES_JSON`** নামে `app/google-services.json` ফাইলের লেখা সেভ করে দিন।
5. `google-services.json` ছাড়া বিল্ড করলেও অ্যাপ আর ক্র্যাশ করবে না—**Offline Mode**-এ ইনবক্স, OTP এবং টোকেন জেনারেটর সব কাজ করবে।

## Firebase Firestore Rules Deploy & Test

```bash
firebase deploy --only firestore:rules
FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js
```
