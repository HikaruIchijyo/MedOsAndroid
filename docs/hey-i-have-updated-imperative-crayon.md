# MedOS — Friends Group Writeup

## What I Verified From The Current App

- Running backend health is up.
- Available now: UpToDate, AMBOSS, Clinic Consult, Drug Reference, Gemini/direct AI route, library, QBank, glossary, Anki, Chrome extension.
- RAG/vectorstore is currently offline, so describe the AI tutor as **work in progress**, not finished.
- Library currently reports **201 books**, so use **200+ textbooks** instead of a fragile exact count.
- QBank stats: **3,659 Step 1 + 4,085 Step 2 CK + 2,136 Step 3 = 9,880 clean questions**.
- Drug reference has **2,668 local drug entries**.
- Clinic Consult/disease layer has **591 diseases**.
- Glossary has **30,738 terms**.
- Reference graph has **19,322 concepts**, **77,967 aliases**, **35,529 source links**, and **11,198 preview media items**.
- Calculator hub has **29 native bedside calculators** plus **190 Lexi calculator entries**.
- Chrome extension uses the same local backend and underlines medical terms on ordinary webpages.

Tone target: warm, personal, technically grounded, and not too corporate. The core story is:

1. Birthday 25: Boards & Beyond Telegram bot solved a real study friction during COVID.
2. Birthday 30: sister starts Step 1, residency is near, so MedOS becomes the next thing you wish existed.
3. The actual differentiator is not "I collected many resources"; it is that the resources are connected.
4. Keep the legal/sharing language careful. Say private learning workstation, local app, demo, data-light shell, or "message me to figure out what is practical." Avoid making the post sound like "DM me for pirated resources."

---

## Main Post

**MedOS — the app I built for my sister, for my future self on a ward, and for anyone who learns medicine by chasing the question.**

Five years ago, on my 25th birthday during COVID, I got tired of a very stupid problem: friends preparing for USMLE were literally parceling hard drives across cities for Boards & Beyond videos.

So I made a free Telegram bot — [@Boardsnbeyondbot](https://t.me/Boardsnbeyondbot) — mostly for my own circle. Around 50,000 people ended up using it, and it is still alive. That was the first time it clicked for me: if you build the thing you wish existed, there is a good chance other people were quietly wishing for it too.

I just turned 30. My sister is starting Step 1 prep. I am a few months away from residency, and even though I took Step 3 two years ago, I still enjoy doing UWorld questions and reading around them. So I built the second thing I wish I had.

It is called **MedOS**.

It is not a startup, not a polished product, and not a website. It is a local Windows medical-learning workstation: the study desk I always wanted, where the resources I already trust stop living in separate rooms and start talking to each other. May be it can be an android app

Some of what it does:

- 🔎 **One search bar for the whole study stack.** Type `DKA` once and MedOS finds the abbreviation, UpToDate topics, UWorld questions and tables, Clinic Consult algorithms/images, textbook chapters, calculators, drugs, AMBOSS articles, and related concepts together.
- 🧠 **Uworld QBank is built into the reading flow.** It currently has about **9,900 latest USMLE questions** across Step 1, Step 2 CK, and Step 3. Question stems, explanations, tables, and images are connected back to AMBOSS, UpToDate, drugs, and source questions.
- 🧩 **The reference layer is the real magic.** MedOS has a local graph of roughly **19,000 medical concepts**, **78,000 aliases**, and **35,000 source links**. When a term appears in a question or article, it can underline like amboss it and open the right quick card: drug, AMBOSS, UWorld table/image, UpToDate topic, or Clinic Consult algorithm.
- 📚 **200+ textbooks in one library.** Fast PDF reader, thumbnails, chapter search, and a way to jump from a topic into a book instead of hunting through folders.
- 💊 **Drug reference.** Around **2,600 local drug entries**, generic/brand search, classes, dosing snippets, black-box warnings, and side-by-side comparison.
- 🧮 **Calculators.** A native bedside calculator hub with things like eGFR, Cockcroft-Gault, anion gap, CHA₂DS₂-VASc, Wells, MELD, SOFA, APACHE II, GCS, NIHSS, APGAR, and more, plus a Lexi calculator database behind it.
- 🦴 **3D anatomy + ortho/AO mode.** A 3D anatomy atlas, structure definitions, clinical relevance, and AO/OTA-style fracture/surgery reference pages.
- 🃏 **Anki integration.** Read-only connection to the local Anki collection, with a dashboard review widget. I wanted it to help without touching or damaging the actual deck.
- 🌐 **Chrome extension.** The same reference sidebar can sit on top of any webpage. Open UWorld or any medical page in Chrome and MedOS can quietly underline terms and open its local reference panel.
- 📱 **Bedside/iPad mode.** It runs on my laptop, but I can open it from my iPad or phone over the same WiFi when I am reading in bed or want a quick lookup.
- 🤖 **AI tutor, still cooking.** The goal is not to build another OpenEvidence. I want a study companion that answers from my own library, AMBOSS, UpToDate, drug refs, and books, then cites where it got the answer and lets me open the source. That part is still a work in progress.

Why I built it:

I built it for my sister at the start of her USMLE journey. I built it for myself, because I am about to start residency and I know there will be days when I want to read a topic from harrison or UTD. And I built it for the version of me who still enjoys solving a UWorld question on go just because the questions are interesting.

I am not a professional developer. I just kept gluing things together until the workflow in my head finally existed on screen.

The honest part:

It is chunky. Right now it is a **30-40 GB Windows-first app**, because most of the value is local and offline. There is no public website, partly because hosting this properly would cost money I do not have, and partly because I do not want to turn a personal learning tool into a public distribution mess.

I also genuinely respect the people who create AMBOSS, UWorld, UpToDate, textbooks, and drug databases. They deserve to be paid for serious professional/exam use. My frustration has always been different: medicine knowledge is split across too many separate boxes. A question, an explanation, a chapter, a drug dose, an anatomy image, and a clinical algorithm should be able to live on the same desk.

MedOS is my attempt to put that desk in one room.

If you want to see it ping me up, test it locally, or help me think through cleaner ways to share a lighter app shell in the future, message me. I am always open.

— Sanjay

---

## Shorter Chat Version

**MedOS** — a local medical-learning workstation I built for my sister, for residency-me, and for anyone who likes learning by following the question.

Five years ago, on my 25th birthday during COVID, I made [@Boardsnbeyondbot](https://t.me/Boardsnbeyondbot) so friends preparing for USMLE could stop parceling hard drives for Boards & Beyond videos. Around 50,000 people ended up using it.

I just turned 30. My sister is starting Step 1. I am a few months from residency. So I built the next thing I wish existed.

MedOS puts UpToDate, AMBOSS, UWorld-style QBank, Clinic Consult, drug reference, calculators, 200+ textbooks, anatomy, AO Surgery, Anki, and a Chrome reference sidebar into one local app. Search `DKA` once and it brings back topics, questions, tables, algorithms, book chapters, drug info, and definitions together.

It has about 9,900 USMLE questions, a 30k-term glossary, a local medical concept graph, drug compare, bedside calculators, 3D anatomy, and an AI tutor that I am still building so it can answer only from trusted sources and cite the chapter/article.

It is not polished and it is not small: 30-40 GB, Windows-first, local/offline. But it is the exact kind of tool I wish I had at the start of prep.

Message me if you want to see it, test it, or help me think through a better way to share a lighter version.

---

## Screen Recording Arc

Keep the recording to **90-120 seconds**.

1. **Open dashboard** — "This is MedOS: my local study desk."
2. **Search `DKA`** — show abbreviation, UpToDate topics, UWorld tables/questions, Clinic Consult images, and a textbook chapter together.
3. **Open a QBank question** — show question + explanation + right-side article/reference panel.
4. **Hover or click a term** — show the color-coded reference card and source links.
5. **Open a UWorld table/image** — show same-screen table or image overlay.
6. **Open Drug Reference** — search `metformin` or `apixaban`, show dosing/warnings and compare.
7. **Open Library** — show book thumbnails and jump to a chapter.
8. **Show calculator hub** — eGFR, MELD, Wells, CHA₂DS₂-VASc, NIHSS, etc.
9. **Show Chrome extension** — underline terms on a webpage and open the side panel.
10. **End with iPad/phone over WiFi** — "Runs on the laptop, readable from bed or bedside."

Suggested voiceover opener:

> "Five years ago I made a Telegram bot because we were literally mailing hard drives for study videos. I just turned 30, my sister is starting Step 1, and I am about to start residency. So I built the next thing I wish existed: one local place where the question, explanation, textbook, drug, calculator, and reference article all know about each other."

---

## Screenshot Captions

1. **Dashboard** — "Everything starts from one local study desk."
2. **Search** — "`DKA` finds topics, tables, questions, algorithms, drugs, books, and definitions together."
3. **QBank** — "Question on the left, explanation and source references one click away."
4. **Hover Card** — "A local concept graph turns terms into source-linked reference cards."
5. **Library** — "200+ textbooks, thumbnails, and chapter-level search."
6. **Drug Reference** — "Generic/brand search, warnings, dosing, and side-by-side comparison."
7. **Calculators** — "Bedside scores without leaving the study flow."
8. **3D Anatomy** — "Structures, definitions, clinical relevance, and ortho/AO mode."
9. **Chrome Extension** — "The same MedOS reference layer on any webpage."
10. **iPad/WiFi** — "Runs locally on the laptop, opens from the iPad on the same network."

---

## Wording To Avoid

- Avoid: "No one cares about legality."
- Better: "This is a private local learning tool, not a public product."

- Avoid: "DM me for all the resources."
- Better: "Message me if you want to see a demo, test it locally, or help me think through a cleaner shareable app shell."

- Avoid: "I made AMBOSS/UWorld/UpToDate free."
- Better: "I connected the resources I already use so studying feels like one workflow instead of fifteen tabs."
