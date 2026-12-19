#!/usr/bin/env python3
"""Rebuilds the data files in app/src/main/assets/ from their public sources.

    python3 tools/build_assets.py            # quran.json, hadith.json, azkar.json
    python3 tools/build_assets.py --fatwa    # also refetch fatwa.json from Islamweb (about 60 requests)

Nothing here writes text of its own: every ayah, hadith, zikr and fatwa title comes from the source named beside it.
To add a hadith book, add a line to HADITH_BOOKS.
"""
import html, json, os, re, sys, time, urllib.parse, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
CACHE = os.path.join(ROOT, "tools", "cache")
UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"


def fetch(url, name):
    os.makedirs(CACHE, exist_ok=True)
    path = os.path.join(CACHE, name)
    if not os.path.exists(path):
        request = urllib.request.Request(url, headers={"User-Agent": UA})
        with urllib.request.urlopen(request, timeout=120) as response, open(path, "wb") as out:
            out.write(response.read())
    with open(path, encoding="utf-8-sig") as f:
        return f.read()


def write(name, data):
    path = os.path.join(ASSETS, name)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, separators=(",", ":"))
    print(f"{name}: {os.path.getsize(path) / 1e6:.1f} MB")


# ── Quran: Tanzil "simple" text with full tashkeel, through api.alquran.cloud; surah names from quran-json ──
def build_quran():
    text = json.loads(fetch("https://api.alquran.cloud/v1/quran/quran-simple", "quran-simple.json"))["data"]["surahs"]
    names = json.loads(fetch("https://cdn.jsdelivr.net/npm/quran-json@3.1.2/dist/quran.json", "quran-names.json"))
    basmala = text[0]["ayahs"][0]["text"].replace("\ufeff", "").strip()
    surahs = []
    for i, surah in enumerate(text):
        ayahs = [a["text"].replace("\ufeff", "").strip() for a in surah["ayahs"]]
        # The source prefixes the basmala to the first ayah of every surah; it is an ayah only in al-Fatihah.
        if i not in (0, 8) and ayahs[0].startswith(basmala):
            ayahs[0] = ayahs[0][len(basmala):].strip()
        assert all(ayahs), i
        surahs.append({"number": i + 1, "name": names[i]["name"], "ayahs": ayahs})
    assert len(surahs) == 114 and sum(len(s["ayahs"]) for s in surahs) == 6236
    write("quran.json", {
        "source": "Tanzil Quran Text (simple, with tashkeel) — tanzil.net, via api.alquran.cloud",
        "license": "Creative Commons Attribution 3.0 — the text may not be changed",
        "surahs": surahs,
    })


# ── Hadith: github.com/fawazahmed0/hadith-api ──
EDITION = "https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/{}.min.json"
# id, edition, Arabic name, grade for every hadith (None = take Al-Albani's grade from the dataset, "" = none)
HADITH_BOOKS = [
    ("bukhari", "ara-bukhari", "صحيح البخاري", "صحيح"),
    ("abudawud", "ara-abudawud", "سنن أبي داود", None),
    ("nawawi", "ara-nawawi", "الأربعون النووية", ""),
    ("qudsi", "ara-qudsi", "الأربعون القدسية", ""),
]
GRADE_WORDS = {
    "Sahih": "صحيح", "Hasan": "حسن", "Daif": "ضعيف", "Very": "جدًا", "Isnaad": "الإسناد", "Maqtu": "مقطوع",
    "Muquf": "موقوف", "Mauquf": "موقوف", "Shadh": "شاذ", "Munkar": "منكر", "Mawdu": "موضوع", "Mutawatir": "متواتر",
    "Mursal": "مرسل", "Hadith": "",
}


def arabic_grade(grade):
    words = [GRADE_WORDS[w] for w in grade.split()]  # an unknown word stops the build: add it to GRADE_WORDS
    if "جدًا" in words:  # "Very Daif" → "ضعيف جدًا"
        words.remove("جدًا")
        words.append("جدًا")
    return " ".join(w for w in words if w)


def clean(text):
    text = re.sub(r"[\u200e\u200f\u202a-\u202e]", "", text)
    text = text.replace(" .", ".").replace(" ،", "،")
    return re.sub(r"\s+", " ", text).strip()


def build_hadith():
    books, hadiths = [], []
    for book_id, edition, name, fixed in HADITH_BOOKS:
        data = json.loads(fetch(EDITION.format(edition), edition + ".json"))
        count = 0
        for h in data["hadiths"]:
            text = clean(h["text"])
            if not text:
                continue
            if fixed is None:
                albani = [g["grade"] for g in h["grades"] if g["name"] == "Al-Albani"]
                if not albani:
                    continue  # no grade from the scholar: leave it out rather than guess one
                grade = arabic_grade(albani[0]) + " (الألباني)"
            else:
                grade = fixed
            hadiths.append({"b": book_id, "n": int(h["hadithnumber"]), "g": grade, "t": text})
            count += 1
        books.append({"id": book_id, "name": name, "count": count, "source": EDITION.format(edition)})
        print(f"  {name}: {count}")
    write("hadith.json", {
        "source": "hadith-api — github.com/fawazahmed0/hadith-api (Arabic editions)",
        "grades": "صحيح البخاري: صحيح. سنن أبي داود: حكم الألباني كما في المصدر. النووية والقدسية: التخريج في نص الحديث.",
        "books": books,
        "hadiths": hadiths,
    })


# ── Azkar: Hisn al-Muslim, from github.com/rn0x/Adhkar-json ──
def build_azkar():
    data = json.loads(fetch("https://raw.githubusercontent.com/rn0x/Adhkar-json/main/adhkar.json", "adhkar.json"))
    chapters = []
    for chapter in data:
        items = [{"text": clean(z["text"]), "count": int(z.get("count") or 1)} for z in chapter["array"] if z["text"].strip()]
        if items:
            chapters.append({"title": chapter["category"].strip(), "items": items})
    write("azkar.json", {
        "source": "حصن المسلم لسعيد بن علي بن وهف القحطاني — github.com/rn0x/Adhkar-json",
        "chapters": chapters,
    })


# ── Fatwa: titles, question summaries and links from Islamweb's own search ──
FATWA_TOPICS = """الطهارة والوضوء|المسح على الجوربين|التيمم|الغسل|الحيض والنفاس|صلاة المسافر|سجود السهو|صلاة الجماعة|صلاة الجمعة|صلاة الوتر|قضاء الصلاة الفائتة|الأذان والإقامة|صلاة الجنازة|صلاة الاستخارة|زكاة المال|زكاة الفطر|زكاة الذهب|الصدقة|صيام رمضان|قضاء الصيام|صيام التطوع|الاعتكاف|ليلة القدر|الحج|العمرة|الأضحية|العقيقة|النكاح|الخطبة|الطلاق|العدة|الرضاع|النفقة|بر الوالدين|صلة الرحم|تربية الأولاد|البيع والشراء|الربا|القرض|الميراث|الوصية|الأيمان والنذور|الكفارات|الذكر والدعاء|قراءة القرآن|الرقية الشرعية|التوبة|اللباس والزينة|الأطعمة والأشربة|السفر|العمل والوظيفة|التأمين|حقوق الجار|الغيبة والنميمة|الرؤى والأحلام|الوسواس""".split("|")
FATWA_RESULT = re.compile(
    r'<h5[^>]*>\s*<a[^>]*href="(/ar/fatwa/(\d+)/[^"]*)"[^>]*>([\s\S]*?)</a>\s*</h5>\s*'
    r'<div class="desc"[^>]*>([\s\S]*?)</div>\s*<div[^>]*class="book-name">([\s\S]*?)</div>'
)


def plain(fragment):
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]*>", "", fragment))).strip()


def build_fatwa():
    fatwas = {}
    for topic in FATWA_TOPICS:
        url = "https://www.islamweb.net/ar/fatwa/?page=websearch&stxt=" + urllib.parse.quote(topic)
        request = urllib.request.Request(url, headers={"User-Agent": UA})
        page = urllib.request.urlopen(request, timeout=30).read().decode("utf-8", "ignore")
        for m in FATWA_RESULT.finditer(page):
            number = int(m.group(2))
            title, question = plain(m.group(3)), re.sub(r"\s*\.\.\.$", "…", plain(m.group(4)))
            if number in fatwas or not title or not question:
                continue
            categories = [plain(c) for c in re.findall(r'itemprop="name">([\s\S]*?)</span>', m.group(5))]
            fatwas[number] = {
                "id": number, "title": title, "question": question,
                "category": categories[-1] if categories else "",
                "url": f"https://www.islamweb.net/ar/fatwa/{number}/",
            }
        print(f"  {topic}: {len(fatwas)}")
        time.sleep(1.2)
    write("fatwa.json", {
        "source": "إسلام ويب — مركز الفتوى (islamweb.net/ar/fatwa)",
        "note": "العنوان وملخّص السؤال ورابط الفتوى فقط؛ نص الجواب في صفحة الفتوى.",
        "fetched": time.strftime("%Y-%m-%d"),
        "fatwas": list(fatwas.values()),
    })


if __name__ == "__main__":
    os.makedirs(ASSETS, exist_ok=True)
    build_quran()
    build_hadith()
    build_azkar()
    if "--fatwa" in sys.argv:
        build_fatwa()
