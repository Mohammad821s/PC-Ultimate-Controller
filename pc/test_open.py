"""How websites open: the browser's command line for each choice, and accounts of browser profiles."""
import json, os, tempfile
import paths
paths.DATA = tempfile.mkdtemp()
import library

C, E, F, O = r"C:\x\chrome.exe", r"C:\x\msedge.exe", r"C:\x\firefox.exe", r"C:\x\opera.exe"
U = "https://www.youtube.com/@name?a=1&b=2"
a = library.browser_args
assert a(C, "Profile 2", U) == [C, "--profile-directory=Profile 2", U]
assert a(C, "Profile 2", U, "window") == [C, "--profile-directory=Profile 2", "--new-window", U]
assert a(C, None, U, "app") == [C, "--app=" + U]
assert a(C, None, U, "private") == [C, "--incognito", U]
assert a(E, "Default", U, "private") == [E, "--profile-directory=Default", "--inprivate", U]
assert a(F, None, U, "private") == [F, "-private-window", U]
assert a(F, None, U) == [F, U]
assert a(O, None, U, "app") == [O, "--new-window", U]
assert a(r"C:\x\other.exe", None, U, "app") == [r"C:\x\other.exe", U]
os.environ["LOCALAPPDATA"] = tempfile.mkdtemp()
d = os.path.join(os.environ["LOCALAPPDATA"], "Google", "Chrome", "User Data")
os.makedirs(d)
json.dump({"profile": {"info_cache": {"Default": {"name": "Me", "user_name": "me@example.com"}, "Profile 1": {"name": "Work"}}}}, open(os.path.join(d, "Local State"), "w"))
if os.name == "nt":
    assert library._chromium_profiles(C) == [{"dir": "Default", "name": "Me", "account": "me@example.com"}, {"dir": "Profile 1", "name": "Work", "account": ""}]
    assert library.profile_dir(C, "work") == "Profile 1"
print("ok")
