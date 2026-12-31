# DeepX Jarvis v4.9.0 BD Edition by Imran (GitHub Release & Push Guide)

এই রিপোজিটরিটি বাংলাদেশি ইউজারদের জন্য অপটিমাইজড **DeepX Jarvis BD Edition (`v4.9.0` / `versionCode 77`)** হিসেবে আপনার নিজের GitHub রিপোজিটরিতে পুশ, বিল্ড ও রিলিজ করার জন্য সম্পূর্ণভাবে প্রস্তুত করা হয়েছে।

## ক্রেডিট (Credits)
- **মূল ডেভেলপার (Original Developer):** **Dipesh Yadav ([Dipeshkrydv/deepx-jarvis](https://github.com/Dipeshkrydv/deepx-jarvis))**: মূল DeepX Jarvis Android কোডবেস, 3D কম্প্যানিয়ন, Accessibility ইঞ্জিন ও Gemini Live আর্কিটেকচারের জন্য পূর্ণ ক্রেডিট ও কৃতজ্ঞতা।
- **বাংলাদেশ এডিশন কাস্টমাইজেশন:** **Imran** ([Telegram @imi114](https://t.me/imi114) · [YouTube @imranthestylishking](https://youtube.com/@imranthestylishking?si=GXPBjJnMdjiPF4ms))

## এই সংস্করণে যা থাকছে (`v4.9.0`)
- **বাংলাদেশি বাংলা (`bn-BD`) ফার্স্ট:** প্রাকৃতিক বাংলাদেশের কথ্য বাংলা ভয়েস ও রিকগনিশন (কোনো অনাকাঙ্ক্ষিত হিন্দি/ইন্ডিয়ান সেটআপ ছাড়া)।
- **Owner Voiceprint Lock & Anti-Noise Gate:** নিজের কণ্ঠ চিনে রাখা ও বাইরের নয়েজ ফিল্টার।
- **Low-Network Adaptive Mode:** ধীরগতির মোবাইল ডেটায় স্মুথ ভয়েস পারফরম্যান্স।
- **Facebook Post Studio:** Facebook ও Facebook Lite-এর পোস্ট পরিষ্কারভাবে পড়া (`See more` / `আরও দেখুন` অটো-এক্সপ্যান্ড), ৭টি রিঅ্যাকশন (`Like, Love, Care, Haha, Wow, Sad, Angry`), বাংলা/ইংরেজিতে পোস্ট লেখা ও পাবলিশ করা, কমেন্ট করা এবং ভয়েস কমান্ড সাপোর্ট।
- **স্মুথ Automation Studio:** ৪টি ক্লিন ট্যাব (`Facebook`, `Reels & Scroll`, `Messages & Calls`, `Controls`), লাইভ Accessibility/Overlay স্ট্যাটাস, ও Quick Notification Reply।
- **বাংলাদেশি ব্যাংকিং ও MFS সুরক্ষা:** bKash, Nagad, Rocket, Upay, CellFin, Astha, Citytouch সহ পাসওয়ার্ড/OTP সুরক্ষা।
- **ক্লিন UI:** অপ্রয়োজনীয় Muse ট্যাব, Skills & Knowledge, AI Call Assistant ও Custom Connect MCP বাদ দিয়ে হালকা `Assistant | Chat` অভিজ্ঞতা।

---

## আপনার GitHub রিপোজিটরিতে পুশ করার নিয়ম

নিজের GitHub রিপো URL বসিয়ে এক কমান্ডে পুশ করুন:

```bash
bash scripts/push-fork-release.sh https://github.com/<আপনার-ইউজারনেম>/deepx-jarvis.git v4.9.0
```

অথবা ম্যানুয়ালি:
```bash
git remote rename origin upstream
git remote add origin https://github.com/<আপনার-ইউজারনেম>/deepx-jarvis.git
git add -A
git commit -m "DeepX Jarvis v4.9.0 BD Edition by Imran"
git push -u origin main
git tag -f v4.9.0
git push -f origin v4.9.0
```

---

## GitHub Actions Signing Secrets (ঐচ্ছিক, রিলিজ আপডেটের জন্য)

ভবিষ্যতে আনইনস্টল ছাড়াই সরাসরি আপডেট দিতে আপনার GitHub রিপোর **Settings -> Secrets and variables -> Actions**-এ এই ৪টি Secret যোগ করুন:

1. `KEYSTORE_BASE64`: আপনার `.jks` ফাইলের base64 (`base64 -w 0 deepx-muse-release.jks`)
2. `SKYDIVE_KEYSTORE_PASSWORD`: Keystore password
3. `SKYDIVE_KEY_ALIAS`: Key alias
4. `SKYDIVE_KEY_PASSWORD`: Key password

> **নিরাপত্তা নোট:** `*.jks` এবং `*.keystore` ফাইল `.gitignore`-এ ব্লক করা আছে। কখনোই কী-স্টোর ফাইল পাবলিক রিপোতে কমিট করবেন না।
