"""The words of the voice commands: python test_voice.py"""
import voice_words as v

O = lambda n: {"do": "open", "name": n}
K = lambda *k: {"do": "keys", "k": list(k)}
UP, DOWN = {"do": "volume_by", "v": 10}, {"do": "volume_by", "v": -10}
FULL = {"do": "media", "a": "fullscreen"}
CASES = {
    "افتح يوتيوب": [O("يوتيوب")], "افتح يوتيوب.": [O("يوتيوب")], "علّي الصوت": [UP], "على الصوت.": [UP], "نصّي الصوت شوية": [{"do": "volume_by", "v": -5}],
    "علي الصوت هواي": [{"do": "volume_by", "v": 25}], "خلي الصوت على خمسين": [{"do": "volume", "v": 50}], "الصوت 30": [{"do": "volume", "v": 30}], "خلي الصوت على خمسه وعشرين": [{"do": "volume", "v": 25}],
    "طفّي الحاسبة": [{"do": "power", "a": "shutdown"}], "طفي الشاشة": [{"do": "power", "a": "screen_off"}], "وقف الفيلم.": [{"do": "play", "on": False}], "وگف": [{"do": "play", "on": False}],
    "كمّل": [{"do": "play", "on": True}], "كبّر الشاشة": [FULL], "رجع عشر ثواني": [{"do": "skip", "s": -10}], "قدم نص دقيقة": [{"do": "skip", "s": 30}], "رجّع": [{"do": "skip", "s": -10}],
    "اكتم الصوت": [{"do": "mute", "on": True}], "سد التاب": [K("ctrl", "w")], "سوي ريستارت للكمبيوتر": [{"do": "power", "a": "restart"}], "ارجع لسطح المكتب": [K("meta", "d")],
    "انزل لجوة": [{"do": "scroll", "n": -7}], "دوّر على مراجعة شاشة بيوتيوب": [{"do": "search", "in": "youtube", "q": "مراجعة شاشة"}],
    "ابحث بيوتيوب عن قطط": [{"do": "search", "in": "youtube", "q": "قطط"}], "دور على قطط وكلاب": [{"do": "search", "in": "google", "q": "قطط وكلاب"}],
    "افتح يوتيوب وبعدين كبّر الشاشة وعلّي الصوت": [O("يوتيوب"), FULL, UP], "افتح يوتيوب. كبر الشاشة. علي الصوت.": [O("يوتيوب"), FULL, UP], "افتح نتفلكس وكبر الشاشة": [O("نتفلكس"), FULL],
    "اكتب السلام عليكم شلونك": [{"do": "type", "s": "السلام عليكم شلونك"}], "اكتب مرحبا وكبر الشاشة": [{"do": "type", "s": "مرحبا وكبر الشاشة"}],
    "اكتب مرحبا وبعدين اضغط انتر": [{"do": "type", "s": "مرحبا"}, K("enter")], "اكتب Hello World": [{"do": "type", "s": "Hello World"}],
    "اضغط كنترول سي": [K("ctrl", "c")], "دوس الت تاب": [K("alt", "tab")], "ممكن تفتح": None, "لو سمحت افتح كروم": [O("كروم")], "الحلقة الجاية": [{"do": "media", "a": "next"}],
    "شغّل كرانشي رول": [O("كرانشي رول")], "سد ديسكورد": [{"do": "close", "name": "ديسكورد"}], "اقفل الحاسبة": [{"do": "power", "a": "lock"}], "الصوت ناصي سوي شي": None,
    "شنو الاخبار اليوم": None, "جهزلي الحاسبة للدراسة": None, "": None, "؟": None, "بدل اللغة": [{"do": "lang"}],
    "open YouTube": [O("YouTube")], "Open YouTube, then full screen.": [O("YouTube"), FULL], "turn the volume up": [UP], "turn up the volume": [UP], "volume 40": [{"do": "volume", "v": 40}],
    "set the volume to 40 percent": [{"do": "volume", "v": 40}], "pause": [{"do": "play", "on": False}], "search YouTube for monitor reviews": [{"do": "search", "in": "youtube", "q": "monitor reviews"}],
    "play lofi beats on youtube": [{"do": "search", "in": "youtube", "q": "lofi beats"}], "shut down the computer": [{"do": "power", "a": "shutdown"}], "mute": [{"do": "mute", "on": True}],
    "type hello and goodbye": [{"do": "type", "s": "hello and goodbye"}], "go back 30 seconds": [{"do": "skip", "s": -30}], "close the tab and open chrome": [K("ctrl", "w"), O("chrome")],
    "press control shift t": [K("ctrl", "shift", "t")], "tell me a joke": None,
}
APPS = [{"name": n, "id": n} for n in ("Google Chrome", "Crunchyroll", "Discord", "Steam", "Spotify", "Blender 5.3", "Rocket League®", "Cyberpunk 2077", "EA SPORTS FC 27", "Fortnite", "File Explorer",
                                       "Settings", "Calculator", "Task Manager", "TEKKEN 8", "Epic Games Launcher", "Telegram", "Claude", "Word", "WordPad", "Notepad", "NVIDIA App")]
SHORT = [{"id": "s1", "name": "YouTube"}, {"id": "s2", "name": "Netflix"}]
NAMES = {"يوتيوب": "YouTube", "نتفلكس": "Netflix", "اليوتيوب": "YouTube", "كرانشي رول": "Crunchyroll", "كران شيرول": "Crunchyroll", "فورتنايت": "Fortnite", "فورتنا": "Fortnite", "ديسكورد": "Discord", "ستيم": "Steam",
         "بلندر": "Blender 5.3", "روكيت ليك": "Rocket League®", "سايبربنك": "Cyberpunk 2077", "فيفا": "EA SPORTS FC 27", "كروم": "Google Chrome", "المتصفح": "Google Chrome", "الملفات": "File Explorer",
         "الاعدادات": "Settings", "تيكن": "TEKKEN 8", "التلكرام": "Telegram", "facebook": "Facebook", "الفيسبوك": "Facebook", "amazon.com": "amazon.com", "discord": "Discord", "word": "Word", "الاله الحاسبه": "Calculator",
         "شي ماموجود": None, "blorb": None, "كلود": "Claude"}
EAR = {"كبر شاشه": [FULL], "علي صوت": [UP], "وقف الفلمم": [{"do": "play", "on": False}], "طفي الحاسبهه": [{"do": "power", "a": "shutdown"}], "شلونك اليوم": None, "شكد الساعه": None}

bad = 0
for table, fn in ((CASES, v.read), (EAR, lambda t: v.read(t) or v.by_ear(t))):
    for text, want in table.items():
        got = fn(text)
        if got != want:
            bad += 1
            print("WRONG", repr(text), "\n   got ", got, "\n   want", want)
for said, want in NAMES.items():
    got = v.find(said, SHORT, APPS)
    if (got[2] if got else None) != want:
        bad += 1
        print("WRONG name", said, "got", got, "want", want)
own = [{"say": ["وضع الفلم", "movie mode"], "steps": [FULL, {"do": "volume", "v": 40}]}]
assert v.read("وضع الفيلم", own) == own[0]["steps"] and v.read("افتح نتفلكس وبعدين وضع الفلم", own) == [O("نتفلكس")] + own[0]["steps"]
for t, want in {"اي متأكد": True, "نعم": True, "لا ماريد": False, "لا": False, "yes": True, "شنو": None, "no thanks": False}.items():
    assert v.yes_or_no(t) is want, t
for steps in CASES.values():
    for s in steps or []:
        assert v.valid(s) and v.label(s), s
assert not v.valid({"do": "run", "cmd": "x"}) and not v.valid({"do": "keys", "k": ["ctrl", "../x"]}) and not v.valid({"do": "power", "a": "format"})
print("voice words:", "all right" if not bad else f"{bad} wrong")
raise SystemExit(1 if bad else 0)
