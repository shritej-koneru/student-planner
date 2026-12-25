# Student Planner

A free, offline student planner for Android: timetable, homework and exams, grades, attendance, subjects, teachers and recordings, in one app.

> **Inspired by School Planner.** This is an independent remake of that app, written from scratch in Kotlin and Jetpack Compose from my own ideas, with extra features it doesn't have. It is not affiliated with or endorsed by the original app or its developers, and it uses its own name and icon.

Everything stays on your phone. There are no accounts, ads, cloud sync or premium tier.

## What it does

- **Timetable** in week or day view. Swipe between weeks, jump back with Today, and see a "now" line across the current day.
- **Agenda, Calendar and Overview** for homework, exams and reminders, with a weekly report chart of what's still open.
- **Grades** with weights, terms, goals and several grading scales, plus **attendance**, **subjects**, **teachers** and **recordings**.
- **Share and backup** a timetable or your whole planner as a file.

## Extra features (not in the original)

- **AI timetable from a photo or PDF.** Pick a screenshot, answer a few preference questions, preview the result and add it. Edit it afterwards by chatting ("move Art to Monday 14:00", "add the teacher's phone").
- **Chat with AI** that sees your timetable, homework, exams, grades and attendance: "what's due before Friday?", "what do I need in the exam to reach my goal?".
- **Homework from a photo.** Snap your homework diary and get tasks with dates and subjects to tick and add.
- **Works offline, optionally.** Settings → AI → *On this phone* downloads an open model (Qwen2.5 1.5B, about 1.6 GB, or Gemma 4 E2B, about 2.5 GB) and runs it on the phone, with no key and no internet. Pictures and PDFs are read as text on the phone first (OCR), which also lets text-only online models take a screenshot. Needs a 64-bit ARM phone; offline answers are slower and less accurate than online models.
- **AI memory.** The AI offers to remember lasting facts (a pass mark, your batch). You see, edit and delete everything it remembers, or switch it off.
- **Saved chat histories**, several chats for each AI screen.
- **In-app updates.** *Settings → Update* checks this repository's latest release and opens its page so you can download the APK. The app also checks when it starts and offers a popup if a newer version exists.

AI features are optional. You bring your own key for ChatGPT (OpenAI), Claude, Gemini, NVIDIA or any OpenAI-compatible endpoint under *Settings → AI*. Keys are encrypted on the device with the Android Keystore. When you use an AI feature, the relevant planner data (never phone numbers or emails) and your questions are sent to the provider you chose.

## Install

Download `student-planner.apk` from the [latest release](../../releases/latest) and open it on your phone (allow installs from your browser or file manager when asked). Android 8.0 or newer.

## Build

Needs JDK 17+ and the Android SDK.

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

For a signed release build, create a `keystore.properties` in the project root (it is git-ignored) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run `./gradlew :app:assembleRelease`.

## Tech

Kotlin, Jetpack Compose (Material 3), kotlinx-serialization. No third-party AI SDK; requests go through plain `HttpURLConnection`.

## Disclaimer

Made as a personal project and learning exercise. School Planner and its name belong to its owners; this repository contains none of its code or assets.
