"""Turns a spoken sentence, already written down, into steps for the PC. No AI here: only words.

Arabic (Iraqi and standard) and English. A sentence may hold several commands ("open YouTube, then full
screen"). Whatever isn't understood is left to the optional AI (voice_ai.py), which may only answer with
the same steps. Nothing in this file touches the PC, so all of it can be tested anywhere.

A step is a small dict: {"do": "media", "a": "mute"}, {"do": "open", "name": "YouTube"}, ...
"""
import difflib
import re

# ---------------------------------------------------------------- letters

_MARKS = re.compile("[\u064b-\u0652\u0670\u0640\u200e\u200f\u200b]")
_LETTERS = str.maketrans("أإآٱىةؤئگڭکیپڤچھہ٠١٢٣٤٥٦٧٨٩", "اااايهويكككيبفجهه0123456789")
_EDGE = " \t\n.,،؛;:!?؟\"'“”«»()[]…-"


def norm(s):
    return _MARKS.sub("", s or "").translate(_LETTERS).lower()


class Words:
    """The sentence word by word, each both as it was written and in its plain form."""

    def __init__(self, text):
        self.raw, self.plain, self.stop = [], [], []
        for w in _MARKS.sub("", text or "").replace("،", "، ").split():
            core = w.strip(_EDGE)
            p = norm(core).replace("'", "")
            if not p:
                if self.stop:
                    self.stop[-1] = True
                continue
            self.raw.append(w.strip(" \"“”«»"))
            self.plain.append(p)
            self.stop.append(w[-1] in ".,،؛;!?؟")  # a pause after this word

    def __len__(self):
        return len(self.plain)


_POLITE = {"رجاء", "رجاءا", "لطفا", "بلا", "زحمه", "please", "يلا", "هسه", "حبيبي", "عيني", "now", "الان", "كلود", "hey", "ok", "اوكي", "طيب", "زين"}
_POLITE_START = [("من", "فضلك"), ("لو", "سمحت"), ("اذا", "ممكن"), ("بدون", "زحمه"), ("can", "you"), ("could", "you"), ("i", "want", "you", "to"), ("i", "want", "to"),
                 ("اريدك",), ("اريد",), ("ممكن",), ("اكدر",), ("لازم",)]

# ---------------------------------------------------------------- numbers and times

_NUM = {"صفر": 0, "واحد": 1, "وحده": 1, "اثنين": 2, "ثنين": 2, "ثلاث": 3, "ثلاثه": 3, "تلاته": 3, "اربع": 4, "اربعه": 4, "خمس": 5, "خمسه": 5, "ست": 6, "سته": 6,
        "سبع": 7, "سبعه": 7, "ثمان": 8, "ثمانيه": 8, "ثماني": 8, "تسع": 9, "تسعه": 9, "عشر": 10, "عشره": 10, "عشرين": 20, "ثلاثين": 30, "اربعين": 40, "خمسين": 50,
        "ستين": 60, "سبعين": 70, "ثمانين": 80, "تسعين": 90, "ميه": 100, "مئه": 100, "مايه": 100, "النص": 50, "للنص": 50, "نص": 50, "نصف": 50,
        "one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9, "ten": 10, "fifteen": 15, "twenty": 20, "thirty": 30,
        "forty": 40, "fifty": 50, "sixty": 60, "seventy": 70, "eighty": 80, "ninety": 90, "hundred": 100, "half": 50,
        "max": 100, "full": 100, "maximum": 100, "للاخير": 100, "الاخير": 100, "كامل": 100, "فول": 100}


_NUM = {norm(k): x for k, x in _NUM.items()}


def number(s):
    """12, "خمسين", "خمسه وعشرين", "twenty five", "50%"; None when it isn't one."""
    total, found = 0, False
    for w in s.replace("%", " ").replace("٪", " ").split():
        if w in ("بالميه", "بالمئه", "بالمايه", "percent", "a", "و", "and"):
            continue
        if w.isdigit():
            v = int(w)
        elif w in _NUM:
            v = _NUM[w]
        elif w[0] == "و" and w[1:] in _NUM:
            v = _NUM[w[1:]]
        else:
            return None
        total += v
        found = True
    return total if found else None


def seconds(s):
    """How long: "عشر ثواني", "نص دقيقه", "دقيقتين", "30 seconds"; None when it isn't a time."""
    s = s.strip()
    fixed = {"دقيقه": 60, "دقيقتين": 120, "نص دقيقه": 30, "نصف دقيقه": 30, "ربع دقيقه": 15, "دقيقه ونص": 90, "a minute": 60, "half a minute": 30, "minute": 60, "ثانيتين": 2}
    if s in fixed:
        return fixed[s]
    m = re.fullmatch(r"(.+?) ?(ثانيه|ثواني|ثوان|seconds?|sec|s)", s)
    if m:
        return number(m[1])
    m = re.fullmatch(r"(.+?) ?(دقيقه|دقايق|دقائق|minutes?|min)", s)
    if m:
        n = number(m[1])
        return n * 60 if n is not None else None
    return number(s)

# ---------------------------------------------------------------- the commands


_LITTLE, _LOTS = r"(?:شويه|شوي|شوييه|قليلا|a little|a bit|slightly)", r"(?:هوايه|هواي|كلش|كثير|جدا|a lot|much|way)"
_HOW = rf"(?: (?P<little>{_LITTLE})| (?P<lots>{_LOTS})| اكثر| بعد| more)*"
_SOUND = r"(?:ل|ب)?(?:ال)?(?:صوت|فوليوم)|(?:the )?(?:volume|sound)"
_FILM = r"(?: (?:هذا |هاي )?(?:ال)?(?:فلم|فيلم|فلمي|فيديو|مقطع|اغنيه|اغاني|موسيقي|حلقه|مسلسل|انمي|the (?:video|movie|music|song|show)|video|movie|music|song|it))?"
_PC = r"(?:ال)?(?:حاسبه|حاسوب|كمبيوتر|كومبيوتر|كمبيوتر|بيسي|بي سي|جهاز|لابتوب)|(?:the |my )?(?:computer|pc|laptop|machine)"
_SCREEN = r"(?:ال)?شاشه|(?:the )?(?:screen|monitor|display)"
_SITE = r"(?:ال)?(?P<site>يوتيوب|يوتوب|اليوتيوب|نتفلكس|نتفليكس|كوكل|قوقل|جوجل|غوغل|كروم|youtube|netflix|google)"
_TAB = r"(?:ال)?(?:تاب|تبويب|تبويبه|صفحه|تام)|(?:the |this )?tab"
_WINDOW = r"(?:هاي |هذا |هذه )?(?:ال)?(?:نافذه|شباك|برنامج|تطبيق)|(?:the |this )?(?:window|app|program)"

_ENGINES = {"يوتيوب": "youtube", "يوتوب": "youtube", "اليوتيوب": "youtube", "youtube": "youtube", "نتفلكس": "netflix", "نتفليكس": "netflix", "netflix": "netflix"}

RULES = []


class _Found:
    """A match in which the same group may stand in several places of the pattern."""

    def __init__(self, m):
        self.m = m
        self.at = {}
        for name, value in m.groupdict().items():
            if value is not None:
                self.at.setdefault(name.rsplit("__", 1)[0], name)

    def __getitem__(self, k):
        return self.m[0] if k == 0 else self.m[self.at[k]] if k in self.at else None

    def groupdict(self):
        return {k: self.m[n] for k, n in self.at.items()}

    def span(self, k):
        return self.m.span(self.at[k]) if k in self.at else (-1, -1)


def _rule(pattern, make):
    count = iter(range(1, 99))
    pattern = re.sub(r"\(\?P<(\w+)>", lambda m: f"(?P<{m[1]}__{next(count)}>", pattern.translate(_LETTERS))
    RULES.append((re.compile(pattern), make))


def _media(a):
    return lambda m, w: [{"do": "media", "a": a}]


def _keys(*k):
    return lambda m, w: [{"do": "keys", "k": list(k)}]


def _change(sign):
    def make(m, w):
        g = m.groupdict()
        n = number(g["n"]) if g.get("n") else None
        if g.get("n") and n is None:
            return None
        v = n if n is not None else 5 if g.get("little") else 25 if g.get("lots") else 10
        return [{"do": "volume_by", "v": sign * min(v, 100)}]
    return make


def _skip(sign):
    def make(m, w):
        n = seconds(m["n"]) if m["n"] else 10
        return [{"do": "skip", "s": sign * n}] if n else None
    return make


def _scroll(sign):
    return lambda m, w: [{"do": "scroll", "n": sign * (3 if m.groupdict().get("little") else 14 if m.groupdict().get("lots") else 7)}]


def _power(a):
    return lambda m, w: [{"do": "power", "a": a}]


# "على" and "علي" are the same letters here once the dots are gone
_UP = r"(?:علي|عليلي|اعلي|ارفع|رفع|ارفعلي|زيد|زود|زيدلي|صعد|كبر|قوي|طول)"
_DOWN = r"(?:نصي|نصيلي|نزل|انزل|نزللي|خفض|اخفض|قلل|وطي|صغر|هدي|خفف|انقص|نقص)"
_STOP = r"(?:سد|سدلي|اغلق|غلق|سكر|سكرلي|اطلع من|اطفي|طفي|close|exit|quit)"
_OPEN = r"(?:افتح|فتح|افتحلي|افتحي|شغل|شغلي|شغللي|روح علي|روح ل|ادخل علي|open(?: up)?|launch|start|run|go to)"

# sound
_rule(rf"{_UP}(?: (?P<little>{_LITTLE}))? (?:{_SOUND}){_HOW}(?: (?:ب|بمقدار |by )?(?P<n>.+))?", _change(1))
_rule(rf"{_DOWN}(?: (?P<little>{_LITTLE}))? (?:{_SOUND}){_HOW}(?: (?:ب|بمقدار |by )?(?P<n>.+))?", _change(-1))
_rule(rf"(?:عليه|عليها|علي){_HOW}", _change(1))
_rule(rf"(?:نصيه|نصي){_HOW}", _change(-1))
_rule(rf"(?:turn |put )?(?:up )?(?:{_SOUND}) up{_HOW}(?: (?:by )?(?P<n>.+))?|(?:turn (?:it )?up|louder){_HOW}|(?:turn up|raise|increase) (?:{_SOUND}){_HOW}(?: (?:by )(?P<n>.+))?", _change(1))
_rule(rf"(?:turn |put )?(?:{_SOUND}) down{_HOW}(?: (?:by )?(?P<n>.+))?|(?:turn (?:it )?down|quieter){_HOW}|(?:turn down|lower|decrease|reduce) (?:{_SOUND}){_HOW}(?: (?:by )(?P<n>.+))?", _change(-1))
_rule(r"(?:اكتم|كتم|اسكت|سكت|طفي|اطفي|كطع|اقطع)(?: لي)? (?:ال)?صوت|(?:سوي )?(?:ميوت|كتم)|mute(?: (?:it|the sound|the volume|sound))?", lambda m, w: [{"do": "mute", "on": True}])
_rule(r"(?:رجع|شغل|افتح|فك|الغي)(?: لي)?(?: كتم)? (?:ال)?صوت|(?:الغي|فك) (?:ال)?(?:ميوت|كتم)|unmute(?: .{0,12})?|sound on", lambda m, w: [{"do": "mute", "on": False}])


def _set_volume(m, w):
    n = number(m["n"] or "")
    return [{"do": "volume", "v": max(0, min(100, n))}] if n is not None else None


_rule(rf"(?:خلي|خل|حط|سوي|اجعل|ضبط|ارفع|نزل|علي|set|put|turn)?(?: ?(?:{_SOUND}))(?: (?:علي|ل|الي|يصير|to|at))? (?P<n>.+)|(?:{_SOUND}) (?P<n>.+)", _set_volume)

# what is playing
_rule(rf"(?:وقف|اوقف|وكف|اوكف|وقفلي|وكفلي|بوز|ثبت|pause|stop|hold on){_FILM}(?: (?:شويه|شوي|دقيقه|ثانيه|لحظه|for a (?:second|minute)))?", lambda m, w: [{"do": "play", "on": False}])
_rule(rf"(?:كمل|كمللي|استمر|واصل|شغل|شغله|بلاي|play|resume|continue|unpause|go on){_FILM}", lambda m, w: [{"do": "play", "on": True}])
_rule(r"(?:شغل |روح )?(?:ال)?(?:حلقه|اغنيه|مقطع|فيديو)? ?(?:ال|لل)?(?:تالي|تاليه|جايه|جاي|بعدها|ل?ي بعدها|الي بعدها|بعده)|سكب|(?:play |go to )?(?:the )?next(?: (?:one|song|episode|video|track))?|skip(?: this| it)?", _media("next"))
_rule(r"(?:رجع |ارجع )?(?:ل|لل|ال)?(?:حلقه|اغنيه|مقطع|فيديو)? ?(?:ال)?(?:سابق|سابقه|قبلها|الي قبلها|قبله)|(?:play |go to )?(?:the )?previous(?: (?:one|song|episode|video|track))?", _media("prev"))
_rule(rf"(?:رجع|ارجع|قدم){_FILM} (?:شويه|شوي)(?: (?:ليوره|لوره|ورا))?", lambda m, w: [{"do": "skip", "s": 10 if m[0].startswith("قدم") else -10}])
_rule(r"(?:رجع|ارجع|رجعه|رجعلي|go back|rewind|back)(?: (?:ليوره|لوره|لورا|ورا|للوراء))?(?: (?:ب|by )?(?P<n>.+))?", _skip(-1))
_rule(r"(?:قدم|قدمه|قدملي|تقدم|forward|fast forward|skip forward|go forward|skip)(?: (?:ليكدام|لكدام|كدام|للامام))?(?: (?:ب|by )?(?P<n>.+))?", _skip(1))
_rule(rf"(?:كبر|كبرلي|ملي|عبي)(?: (?:{_SCREEN}|(?:ال)?(?:فلم|فيلم|فيديو|صوره|مقطع)))(?: كلها)?|كبرها|كبره|(?:خليها? )?(?:ملء|ملئ|ملي|فل|فول) (?:ال)?(?:شاشه|سكرين)|(?:go |make it )?full ?screen", _media("fullscreen"))
_rule(rf"(?:صغر|صغرلي)(?: (?:{_SCREEN}|(?:ال)?(?:فلم|فيلم|فيديو|صوره|مقطع)))|صغرها|(?:اطلع|طلع) من (?:ملء |ملي |فل |فول )?(?:ال)?(?:شاشه|سكرين)|exit full ?screen|leave full ?screen", _keys("esc"))

# windows and keys
_rule(r"(?:ارجع|روح|رجع|رجعني|وديني|اظهر|طلعلي|افتح)?(?: ?(?:ل|الي ))?(?:ال)?(?:سطح مكتب|سطح المكتب|لسطح المكتب|ديسكتوب)|(?:show |go to )?(?:the )?desktop|صغر كلشي|minimi[sz]e (?:all|everything)", _keys("meta", "d"))
_rule(r"(?:بدل|غير|حول)(?: بين)? (?:ال)?(?:برنامج|برامج|تطبيق|نافذه|شباك)|(?:switch|change)(?: the)? (?:app|window|program)s?|alt tab", _keys("alt", "tab"))
_rule(r"(?:بدل|غير|حول)(?: لي)? (?:ال)?(?:لغه|لغه الكيبورد|لغه الكتابه|كيبورد)|(?:switch|change)(?: the)?(?: keyboard)? language", lambda m, w: [{"do": "lang"}])
_rule(r"(?:افتح |سوي )?(?:ال)?(?:تاب|تبويب|صفحه) (?:ال)?(?:جديد|جديده)|(?:open )?(?:a )?new tab", _keys("ctrl", "t"))
_rule(rf"{_STOP} (?:هذا |هاي |هذه )?(?:{_TAB})", _keys("ctrl", "w"))
_rule(rf"{_STOP} (?:{_WINDOW})", _keys("alt", "f4"))
_rule(r"(?:صغر|نزل) (?:ال)?(?:نافذه|شباك|برنامج)|minimi[sz]e(?: (?:it|the window|this))?", _keys("meta", "down"))
_rule(r"(?:انسخ|نسخ|كوبي|copy)(?: .{0,10})?", _keys("ctrl", "c"))
_rule(r"(?:الصق|لصق|بيست|paste)(?: .{0,10})?", _keys("ctrl", "v"))
_rule(r"(?:قص|كت|cut)(?: it| this)?", _keys("ctrl", "x"))
_rule(r"(?:تراجع|اندو|undo)(?: .{0,10})?", _keys("ctrl", "z"))
_rule(r"(?:احفظ|سيف|save)(?: .{0,10})?", _keys("ctrl", "s"))
_rule(r"(?:حدد|اختار|ظلل) (?:ال)?(?:كل|كلشي|الكل)|select all", _keys("ctrl", "a"))
_rule(r"(?:حدث|ريفرش|جدد|حدثلي)(?: (?:ال)?صفحه)?|refresh(?: .{0,10})?|reload(?: .{0,10})?", _keys("f5"))
_rule(r"(?:خذ |اخذ |سوي |صور )?(?:ال)?(?:سكرين ?شوت|لقطه(?: ال)? ?شاشه|شاشه)|(?:take a )?screenshot", lambda m, w: None if m[0] in ("شاشه", "الشاشه") else [{"do": "keys", "k": ["meta", "shift", "s"]}])
_rule(rf"(?:انزل|نزل|نزللي|scroll down|go down|down|سكرول)(?: (?:جوه|لجوه|لجوا|جوا|ليجوه|لتحت|تحت|للاسفل|بالصفحه))?{_HOW}", _scroll(-1))
_rule(rf"(?:اصعد|صعد|صعدلي|scroll up|go up|up)(?: (?:فوق|لفوق|ليفوك|فوك|لفوك|للاعلي|بالصفحه))?{_HOW}", _scroll(1))
_rule(r"(?:دبل كليك|دبل كلك|ضغطتين|double click)", lambda m, w: [{"do": "mouse", "a": "double"}])
_rule(r"(?:(?:اضغط|دوس|سوي) )?(?:كليك|كلك|زر) (?:ال)?يمين|اضغط يمين|right click", lambda m, w: [{"do": "mouse", "a": "right"}])
_rule(r"(?:اضغط|دوس|انقر|كليك|كلك|click|tap)(?: (?:هنا|هناك|عليه|عليها|here|it))?", lambda m, w: [{"do": "mouse", "a": "left"}])

# the PC itself
_rule(rf"(?:طفي|اطفي|سد|اغلق|سكر) (?:{_SCREEN})|(?:turn off|switch off) (?:{_SCREEN})|(?:{_SCREEN}) off", _power("screen_off"))
_rule(rf"(?:طفي|اطفي|طفيلي|سد|اغلق|سكر|شت داون)(?: لي)? (?:{_PC})|شت داون|shut ?down(?: (?:{_PC}))?|(?:turn off|switch off|power off) (?:{_PC})", _power("shutdown"))
_rule(rf"(?:سوي |اعمل )?(?:ريستارت|رستارت|ريستارد|restart|reboot)(?: (?:ل|لل)?(?:{_PC}|كمبيوتر|حاسبه))?|(?:اعد|عيد|اعاده) تشغيل(?: (?:{_PC}))?", _power("restart"))
_rule(rf"(?:نوم|نيم|نيملي|خلي) (?:{_PC})(?: (?:تنام|ينام|نايم|نايمه))?|سليب|(?:go to |put (?:{_PC}) to )?sleep(?: (?:{_PC}))?", _power("sleep"))
_rule(rf"(?:اقفل|قفل|لوك)(?: (?:{_PC}|{_SCREEN}))?|lock(?: (?:{_PC}|{_SCREEN}))?", _power("lock"))
_rule(r"(?:الغي|كنسل|بطل|لا تطفي|لا تطفيها|cancel)(?: .{0,16})?", _power("cancel"))


def _search(m, w):
    g = m.groupdict()
    q = w(m, "q")
    if not q:
        return None
    return [{"do": "search", "in": _ENGINES.get(g.get("site"), "google"), "q": q}]


_IN = r"(?:ب|في |علي |on |in )"
_ON_SITE = _IN + " ?" + _SITE
_rule(rf"(?:دور|دورلي|ابحث|ابحثلي|سيرج|فتش|search|look|find|look up)(?: لي)?(?: (?:{_ON_SITE}|{_SITE}))?(?: (?:عن|علي|for))? (?P<q>.+?)(?: {_ON_SITE})?", _search)
_rule(r"(?:google|كوكل) (?P<q>.+)", _search)
_rule(rf"(?:شغل|شغلي|شغللي|حطلي|طلعلي|افتحلي|افتح|play|put on) (?P<q>.+?) {_ON_SITE}", _search)


def _type(m, w):
    s = w(m, "q")
    return [{"do": "type", "s": s}] if s else None


_rule(r"(?:اكتب|اكتبلي|اكتبي|type|write|كتب) (?P<q>.+)", _type)

_KEY = {"كنترول": "ctrl", "كونترول": "ctrl", "كونترل": "ctrl", "كنترل": "ctrl", "control": "ctrl", "ctrl": "ctrl", "شفت": "shift", "شيفت": "shift", "shift": "shift",
        "الت": "alt", "اولت": "alt", "alt": "alt", "ويندوز": "meta", "وندوز": "meta", "windows": "meta", "win": "meta", "انتر": "enter", "ادخال": "enter", "enter": "enter",
        "سبيس": "space", "مسافه": "space", "المسافه": "space", "space": "space", "تاب": "tab", "tab": "tab", "اسكيب": "esc", "اسكب": "esc", "هروب": "esc", "escape": "esc", "esc": "esc",
        "دليت": "delete", "ديليت": "delete", "delete": "delete", "باكسبيس": "backspace", "backspace": "backspace", "حذف": "backspace", "مسح": "backspace",
        "فوق": "up", "فوك": "up", "up": "up", "تحت": "down", "جوه": "down", "down": "down", "يمين": "right", "right": "right", "يسار": "left", "left": "left", "هوم": "home", "home": "home", "end": "end",
        "سي": "c", "في": "v", "اكس": "x", "زد": "z", "زي": "z", "اي": "a", "اس": "s", "تي": "t", "دبليو": "w", "بي": "b", "دي": "d", "ار": "r", "ان": "n", "ام": "m", "ال": "l", "كي": "k", "جي": "g", "او": "o", "واي": "y"}
_FKEY = re.compile(r"(?:f|اف) ?(\d{1,2})")
_FILL = {"زر", "الزر", "سهم", "السهم", "حرف", "مفتاح", "علي", "و", "plus", "and", "the", "key", "arrow", "ثم"}


def keys_of(s):
    m = _FKEY.fullmatch(s)
    if m and 1 <= int(m[1]) <= 12:
        return ["f" + m[1]]
    s = s.replace("باك سبيس", "backspace").replace("back space", "backspace").replace("+", " ")
    s = _FKEY.sub(r"f\1", s)
    out = []
    for w in s.split():
        if w in _FILL:
            continue
        k = _KEY.get(w) or (w if re.fullmatch(r"[a-z0-9]|f([1-9]|1[0-2])", w) else None)
        if k is None and w[0] == "و":
            k = _KEY.get(w[1:])
        if k is None:
            return None
        out.append(k)
    return out if 0 < len(out) <= 4 else None


def _press(m, w):
    k = keys_of(m["q"])
    return [{"do": "keys", "k": k}] if k else None


_rule(r"(?:اضغط|دوس|اضغطلي|انقر|press|hit|push)(?: علي)? (?P<q>.+)", _press)
_rule(r"(?P<q>انتر|enter|اسكيب|escape|سبيس|space)", _press)


def _close(m, w):
    name = w(m, "q")
    return [{"do": "close", "name": name}] if name else None


def _open(m, w):
    name = w(m, "q")
    return [{"do": "open", "name": name}] if name else None


_rule(rf"(?:سد|سدلي|اغلق|غلق|سكر|سكرلي|close|quit|exit) (?P<q>.+)", _close)
_rule(rf"{_OPEN} (?:لي |the )?(?:(?:برنامج|تطبيق|موقع|لعبه|app|website|game) )?(?P<q>.+)", _open)

# Short commands by ear: when the writing has a slip ("كبر شاشه", "وكفلفلم"), the closest of these is taken.
BY_EAR = ["افتح يوتيوب", "علي الصوت", "نصي الصوت", "نزل الصوت", "ارفع الصوت", "اكتم الصوت", "شغل الصوت", "رجع الصوت", "وقف الفلم", "وقف الفيديو", "كمل الفلم", "كمل الفيديو", "شغل الفلم",
          "كبر الشاشه", "صغر الشاشه", "طفي الشاشه", "طفي الحاسبه", "طفي الكمبيوتر", "سوي ريستارت", "سد التاب", "سد النافذه", "سد البرنامج", "تاب جديد", "الحلقه الجايه", "سطح المكتب", "ارجع لسطح المكتب",
          "رجع عشر ثواني", "قدم عشر ثواني", "انزل لجوه", "اصعد لفوق", "اقفل الحاسبه", "نوم الحاسبه", "بدل اللغه", "بدل البرنامج", "دبل كليك", "كليك يمين", "حدث الصفحه", "سكرين شوت", "حدد الكل",
          "full screen", "volume up", "volume down", "turn up the volume", "turn down the volume", "shut down the computer", "turn off the screen", "close the tab", "close the window", "show desktop", "next episode", "restart the computer", "lock the computer"]
_EAR = str.maketrans({"ق": "ك", "ط": "ت", "ص": "س", "ث": "س", "ض": "د", "ظ": "ز", "ذ": "ز", "ح": "ه", "ا": None, "ع": None, " ": None})


def _ear(s):
    return s.translate(_EAR)

# ---------------------------------------------------------------- splitting and reading


_STRONG = {"وبعدين", "بعدين", "ثم", "وبعدها", "then", "وبعد"}
_AND = {"and", "و"}


def _one(words, i, j, phrases):
    """Steps for the words from i to j as one command, or None."""
    while i < j and words.plain[i] in _POLITE:
        i += 1
    while j > i and words.plain[j - 1] in _POLITE:
        j -= 1
    if i >= j:
        return None
    for start in [()] + _POLITE_START:
        n = len(start)
        if start and tuple(words.plain[i:i + n]) != start:
            continue
        if i + n >= j:
            continue
        steps = _match(words, i + n, j, phrases)
        if steps:
            return steps
    return None


def _match(words, i, j, phrases):
    text = " ".join(words.plain[i:j])
    own = own_phrase(text, phrases)
    if own:
        return own

    def written(m, group):
        """What the person said in this part, in their own spelling."""
        a, b = m.span(group)
        if a < 0:
            return ""
        first = i + text[:a].count(" ")
        last = i + text[:b].count(" ")
        out = words.raw[first:last + 1]
        lead = a - (text.rfind(" ", 0, a) + 1)  # the capture may start inside a word
        if lead:
            out = [out[0][lead:]] + out[1:]
        return " ".join(out).strip(_EDGE + "،")

    for pattern, make in RULES:
        m = pattern.fullmatch(text)
        if m:
            steps = make(_Found(m), written)
            if steps:
                return steps
    return None


def own_phrase(text, phrases):
    """The person's own sentences, allowing for a small slip of the writing."""
    best, score = None, 0.0
    for p in phrases or []:
        for say in p.get("say", []):
            s = " ".join(Words(say).plain)
            r = 1.0 if s == text else difflib.SequenceMatcher(None, _ear(s), _ear(text)).ratio() if len(s) >= 5 else 0
            if r > score:
                best, score = p, r
    return [dict(s) for s in best["steps"]] if best and score >= 0.86 else None


def _starts(words, i):
    """Whether a command may start at this word, and how sure that is (2: "then", 1: "and" or a pause)."""
    w = words.plain[i]
    if w in _STRONG:
        return 2, 1
    if w in _AND:
        return (2, 2) if words.plain[i + 1:i + 2] == ["then"] else (1, 1)
    if words.stop[i - 1]:
        return 1, 0
    if w[0] == "و" and len(w) > 2:
        return 1, 0
    return 0, 0


def _read(words, i, phrases, depth=0):
    n = len(words)
    if i >= n:
        return []
    if depth < 8:
        for j in range(i + 1, n):
            sure, drop = _starts(words, j)
            if not sure:
                continue
            first = _one(words, i, j, phrases)
            if not first or (first[-1]["do"] == "type" and sure < 2):
                continue  # "write hello and goodbye" is one text
            k = j + drop
            if k >= n:
                continue
            w = words.plain[k]
            glued = not drop and w[0] == "و" and len(w) > 2 or (drop and w[0] == "و" and len(w) > 3)
            for strip in ((True, False) if glued else (False,)):
                if strip:
                    keep = words.plain[k], words.raw[k]
                    words.plain[k], words.raw[k] = w[1:], words.raw[k][1:]
                rest = _read(words, k, phrases, depth + 1)
                if strip:
                    words.plain[k], words.raw[k] = keep
                if rest:
                    return first + rest
    return _one(words, i, n, phrases)


def read(text, phrases=None):
    """All steps of a sentence, or None when some part of it isn't known."""
    words = Words(text)
    if not len(words) or len(words) > 80:
        return None
    steps = _read(words, 0, phrases)
    return steps[:12] if steps else None


def by_ear(text):
    """Second try for a short sentence with a slip in it. None when nothing is close, or two are."""
    t = " ".join(Words(text).plain)
    if not 4 <= len(t) <= 40:
        return None
    scored = sorted(((difflib.SequenceMatcher(None, _ear(c), _ear(t)).ratio(), c) for c in (norm(c) for c in BY_EAR)), reverse=True)
    if scored[0][0] < 0.8:
        return None
    best = read(scored[0][1])
    for r, c in scored[1:4]:
        if scored[0][0] - r < 0.05 and read(c) != best:
            return None
    return best


def open_by_ear(text, shortcuts=(), apps=()):
    """ "open" run together with the name, or itself misheard: "افتحني تفلك" is still Netflix."""
    t = " ".join(Words(text).plain)
    m = re.match(r"(?:افتح|فتح|شغل|open|launch)(?:لي)? ?(.{3,30})$", t)
    names = [m[1]] if m else []
    first, _, rest = t.partition(" ")
    if len(rest) >= 3 and len(rest.split()) <= 3 and max(difflib.SequenceMatcher(None, _ear(first), _ear(o)).ratio() for o in ("افتح", "شغل")) >= 0.6:
        names.append(rest)
    for n in names:
        f = find(n, shortcuts, apps)
        if f:
            return [{"do": "open", "name": f[2]}]
    return None


_YES = {"اي", "ايه", "ايي", "نعم", "نعمم", "متاكد", "اكيد", "تمام", "اوكي", "سويها", "يلا", "yes", "yeah", "yep", "sure", "ok", "okay", "confirm", "طفيها", "طفي", "اه"}
_NO = {"لا", "لاا", "كلا", "الغي", "كنسل", "بطل", "مااريد", "ماريد", "no", "nope", "cancel", "stop", "dont"}


def yes_or_no(text):
    """True, False, or None when it is neither."""
    w = Words(text).plain
    if any(x in _NO for x in w):
        return False
    return True if any(x in _YES for x in w) else None


def is_arabic(text):
    return bool(re.search("[\u0600-\u06ff]", text or ""))

# ---------------------------------------------------------------- names of programs and sites


# what people say -> what it is called
SPOKEN = {"يوتيوب": "youtube", "يوتوب": "youtube", "نتفلكس": "netflix", "نتفليكس": "netflix", "كوكل": "google", "جوجل": "google", "قوقل": "google", "غوغل": "google", "كروم": "chrome",
          "كوكل كروم": "chrome", "متصفح": "chrome", "browser": "chrome", "واتساب": "whatsapp", "واتس اب": "whatsapp", "واتس": "whatsapp", "تلكرام": "telegram", "تليكرام": "telegram", "تيليجرام": "telegram",
          "انستا": "instagram", "انستغرام": "instagram", "انستكرام": "instagram", "فيس": "facebook", "فيسبوك": "facebook", "تيك توك": "tiktok", "جيميل": "gmail", "ايميل": "gmail", "بريد": "gmail",
          "جات جي بي تي": "chatgpt", "شات جي بي تي": "chatgpt", "كلود": "claude", "خرائط": "google maps", "ترجمه": "google translate", "كتهب": "github", "كيت هب": "github", "تويتر": "x",
          "اعدادات": "settings", "ضبط": "settings", "ملفات": "file explorer", "الفايلات": "file explorer", "files": "file explorer", "explorer": "file explorer", "مفكره": "notepad",
          "اله حاسبه": "calculator", "حاسبه ارقام": "calculator", "calc": "calculator", "رسام": "paint", "مدير مهام": "task manager", "تاسك مانجر": "task manager", "تاسك منجر": "task manager",
          "متجر": "microsoft store", "ستور": "microsoft store", "وورد": "word", "اكسل": "excel", "ايج": "edge", "فايرفوكس": "firefox", "شاهد": "shahid", "امازون": "amazon", "ويكيبيديا": "wikipedia",
          "كاميرا": "camera", "كراند": "grand theft auto", "جي تي اي": "grand theft auto", "gta": "grand theft auto", "فيفا": "ea sports fc", "ببجي": "pubg", "كود": "visual studio code"}

SPOKEN = {norm(k): x for k, x in SPOKEN.items()}
SITES = {"youtube": "https://www.youtube.com", "netflix": "https://www.netflix.com", "google": "https://www.google.com", "gmail": "https://mail.google.com", "facebook": "https://www.facebook.com",
         "instagram": "https://www.instagram.com", "tiktok": "https://www.tiktok.com", "whatsapp": "https://web.whatsapp.com", "telegram": "https://web.telegram.org", "chatgpt": "https://chatgpt.com",
         "claude": "https://claude.ai", "github": "https://github.com", "google maps": "https://maps.google.com", "google translate": "https://translate.google.com", "x": "https://x.com",
         "twitter": "https://x.com", "shahid": "https://shahid.mbc.net", "twitch": "https://www.twitch.tv", "reddit": "https://www.reddit.com", "amazon": "https://www.amazon.com",
         "wikipedia": "https://www.wikipedia.org", "spotify": "https://open.spotify.com", "crunchyroll": "https://www.crunchyroll.com", "discord": "https://discord.com/app"}

SEARCH = {"google": "https://www.google.com/search?q=", "youtube": "https://www.youtube.com/results?search_query=", "netflix": "https://www.netflix.com/search?q="}

_AR_SOUND = {**dict.fromkeys("ب", "b"), **dict.fromkeys("تط", "t"), **dict.fromkeys("ثسصزذظ", "s"), **dict.fromkeys("جقكغ", "k"), **dict.fromkeys("دض", "d"), "ر": "r", "ش": "x", "ف": "f", "ل": "l",
             "م": "m", "ن": "n", "ح": "h", "خ": "h"}
_EN_SOUND = {**dict.fromkeys("bp", "b"), "t": "t", **dict.fromkeys("sz", "s"), **dict.fromkeys("kgqj", "k"), "d": "d", "r": "r", **dict.fromkeys("fv", "f"), "l": "l", "m": "m", "n": "n"}


def sound(s):
    """The consonants only, so "كرانشي رول" and "Crunchyroll" come out the same."""
    s = norm(s)
    out = []
    i = 0
    while i < len(s):
        c, two = s[i], s[i:i + 2]
        if two == "ch":
            out.append("k" if s[i + 2:i + 3] == "r" else "x"); i += 2; continue
        if two == "sh":
            out.append("x"); i += 2; continue
        if two == "ph":
            out.append("f"); i += 2; continue
        if two == "ck":
            out.append("k"); i += 2; continue
        if c == "c":
            out.append("s" if s[i + 1:i + 2] in ("e", "i", "y") else "k")
        elif c == "x":
            out += ["k", "s"]
        elif c.isdigit():
            out.append(c)
        else:
            v = _AR_SOUND.get(c) or _EN_SOUND.get(c)
            if v:
                out.append(v)
        i += 1
    return "".join(c for n, c in enumerate(out) if n == 0 or c != out[n - 1])


def _strip_the(s):
    return " ".join(w[2:] if w.startswith("ال") and len(w) > 4 else w for w in s.split())


def closeness(said, name):
    """0 to 1: how well a spoken name fits the real one."""
    a, b = said, " ".join(Words(name).plain)
    if not a or not b:
        return 0.0
    if a == b:
        return 1.0
    if re.search(r"(?:^| )" + re.escape(a) + r"(?: |$)", b):
        return 0.95 - min(0.1, 0.004 * (len(b) - len(a)))
    if is_arabic(a) == is_arabic(b):
        r = difflib.SequenceMatcher(None, a.replace(" ", ""), b.replace(" ", "")).ratio()
        return r * 0.94 if r > 0.75 else 0.0
    x, y = sound(a), sound(b)
    if len(x) < 3 or len(y) < 3:
        return 0.0
    r = difflib.SequenceMatcher(None, x, y).ratio()
    if len(x) >= 4 and y.startswith(x):
        r = max(r, 0.86)
    return r * 0.92


def find(name, shortcuts=(), apps=()):
    """What "open <name>" means here: ("shortcut", id, name), ("app", id, name), ("site", address, name) or None."""
    plain = " ".join(Words(name).plain)
    if re.fullmatch(r"[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}(?:/\S*)?", plain):
        return "site", "https://" + name.strip(_EDGE).lower(), name.strip(_EDGE)
    for said in dict.fromkeys((plain, _strip_the(plain))):
        said = SPOKEN.get(said, said)
        best = max(((closeness(said, s["name"]), 1, ("shortcut", s["id"], s["name"])) for s in shortcuts), default=(0,), key=lambda t: t[0])
        if best[0] >= 0.72:
            return best[2]
        if said in SITES and not any(closeness(said, a["name"]) >= 0.9 for a in apps):
            return "site", SITES[said], said.title() if len(said) > 1 else said.upper()
        best = max(((closeness(said, a["name"]), -len(a["name"]), ("app", a["id"], a["name"])) for a in apps), default=(0,), key=lambda t: t[:2])
        if best[0] >= 0.72:
            return best[2]
        near = max(((closeness(said, s), s) for s in list(SITES) if len(s) > 2), default=(0, ""))
        if near[0] >= 0.75:
            return "site", SITES[near[1]], near[1].title()
        ar = max(((difflib.SequenceMatcher(None, _ear(said), _ear(k)).ratio(), k) for k in SPOKEN if len(k) > 4), default=(0, ""))
        if ar[0] >= 0.75 and SPOKEN[ar[1]] != said:
            return find(SPOKEN[ar[1]], shortcuts, apps)
    return None

# ---------------------------------------------------------------- how a step reads on the phone


_POWER = {"shutdown": "Shut down", "restart": "Restart", "sleep": "Sleep", "lock": "Lock", "screen_off": "Screen off", "cancel": "Cancel shutdown"}
_MEDIA = {"next": "Next", "prev": "Previous", "fullscreen": "Full screen", "playpause": "Play or pause", "mute": "Mute or sound on", "volup": "Volume up", "voldown": "Volume down",
          "left": "Back 10 s", "right": "Forward 10 s"}
_NAMES = {"ctrl": "Ctrl", "alt": "Alt", "shift": "Shift", "meta": "Win", "esc": "Esc"}


def label(s):
    d = s.get("do")
    if d == "open":
        return "Open " + s.get("name", "")
    if d == "close":
        return "Close " + s.get("name", "")
    if d == "search":
        return f"Search {({'youtube': 'YouTube', 'netflix': 'Netflix'}).get(s.get('in'), 'Google')}: {s.get('q', '')}"
    if d == "type":
        return "Type: " + s.get("s", "")
    if d == "volume":
        return f"Volume {s.get('v')}%"
    if d == "volume_by":
        return f"Volume {'up' if s.get('v', 0) > 0 else 'down'} {abs(s.get('v', 0))}%"
    if d == "mute":
        return "Mute" if s.get("on") else "Sound on"
    if d == "play":
        return "Play" if s.get("on") else "Pause"
    if d == "skip":
        return f"{'Forward' if s.get('s', 0) > 0 else 'Back'} {abs(s.get('s', 0))} s"
    if d == "scroll":
        return "Scroll up" if s.get("n", 0) > 0 else "Scroll down"
    if d == "mouse":
        return {"left": "Click", "right": "Right click", "double": "Double click", "middle": "Middle click"}.get(s.get("a"), "Click")
    if d == "keys":
        return " + ".join(_NAMES.get(k, k.upper() if len(k) < 3 else k.capitalize()) for k in s.get("k", []))
    if d == "lang":
        return "Switch keyboard language"
    if d == "power":
        return _POWER.get(s.get("a"), "Power")
    if d == "media":
        return _MEDIA.get(s.get("a"), "Media")
    return "Step"


def valid(s):
    """Only steps this file could have made itself may run: what comes from the phone or the AI is checked here."""
    if not isinstance(s, dict):
        return False
    d = s.get("do")

    def num(k, lo, hi):
        return isinstance(s.get(k), (int, float)) and not isinstance(s.get(k), bool) and lo <= s[k] <= hi

    def text(k, most):
        return isinstance(s.get(k), str) and 0 < len(s[k].strip()) <= most

    return {
        "open": lambda: text("name", 120), "close": lambda: text("name", 120),
        "search": lambda: s.get("in") in SEARCH and text("q", 300), "type": lambda: text("s", 4000),
        "volume": lambda: num("v", 0, 100), "volume_by": lambda: num("v", -100, 100),
        "mute": lambda: isinstance(s.get("on"), bool), "play": lambda: isinstance(s.get("on"), bool),
        "skip": lambda: num("s", -3600, 3600), "scroll": lambda: num("n", -60, 60),
        "mouse": lambda: s.get("a") in ("left", "right", "double", "middle"),
        "keys": lambda: isinstance(s.get("k"), list) and 0 < len(s["k"]) <= 4 and all(isinstance(k, str) and re.fullmatch(r"[a-z0-9]{1,12}", k) for k in s["k"]),
        "lang": lambda: True, "power": lambda: s.get("a") in _POWER, "media": lambda: s.get("a") in _MEDIA,
    }.get(d, lambda: False)()
