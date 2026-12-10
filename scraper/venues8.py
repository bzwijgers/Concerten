"""België (oktober 2026): AB, Botanique, Trix, De Roma, Het Depot, Handelsbeurs, Cactus, De Kreun (Wilde Westen), 4AD, N9,
De Casino, Reflektor en Het Bos. Alles van de eigen sites (of hun eigen ticketwinkel)."""
import re
from common import *
from venues6 import _from_urls, _links, stager

# key: (lijstpagina's, patroon voor concertpagina's, naam die van de paginatitel af moet)
SITES = {
    "ab": (["https://www.abconcerts.be/nl/agenda"], r"abconcerts\.be/nl/agenda/[^/]+/[A-Za-z0-9]{10,}$", "Ancienne Belgique|AB"),
    "botanique": (["https://botanique.be/nl/concerts"], r"botanique\.be/nl/concert/[^/]+$", "Botanique"),
    "trix": (["https://www.trixonline.be/nl/programma"], r"trixonline\.be/nl/event/[^/]+$", "Trix"),
    "roma": (["https://www.deroma.be/nl/", "https://www.deroma.be/nl/agenda"], r"deroma\.be/nl/event/[^/]+$", "De Roma"),
    "depot": (["https://www.hetdepot.be/programma"], r"hetdepot\.be/concert/20\d\d/[^/]+$", "Het Depot"),
    "ha": (["https://www.haconcerts.be/nl/concertagenda"], r"haconcerts\.be/nl/concertagenda/concerten/[^/]+$", "Handelsbeurs|HA Concerts"),
    "kreun": (["https://www.wildewesten.be/nl/agenda"], r"wildewesten\.be/nl/event/[^/]+$", "Wilde Westen|De Kreun"),
    "n9": (["https://www.n9.be/agenda/"], r"n9\.be/agenda/\d+-[^/]+/?$", "N9"),
    "casino": (["https://decasino.be/"], r"decasino\.be/concert/[^/]+/?$", "De Casino"),
    "reflektor": (["https://reflektor.be/agenda/"], r"reflektor\.be/nl/concert/[^/]+/?$", "Reflektor"),
    "bos": (["https://www.hetbos.be/programma"], r"hetbos\.be/programma/evenement/[^/]+/?$", "Het Bos"),
    "olt": (["https://www.oltrivierenhof.be/nl/programma"], r"oltrivierenhof\.be/nl/programma/[^/]+/[A-Za-z0-9]{10,}/?$", "OLT Rivierenhof"),
}
BASES = {k: re.match(r"https?://[^/]+", v[0][0]).group(0) for k, v in SITES.items()}
# agenda's met paginering: (eerste paginanummer, maximum)
PAGED = {"ab": (2, 30), "trix": (2, 10), "depot": (1, 12), "kreun": (2, 10)}
# agenda's waarvan de sitemap alle concertpagina's bevat
SITEMAP = {"ha": "https://www.haconcerts.be/sitemap.xml", "reflektor": "https://reflektor.be/sitemap.xml"}


def _site(key):
    pages, pat, strip = SITES[key]
    urls = []
    def add(h):
        new = [u for u in _links(h, BASES[key], pat) if u not in urls]
        urls.extend(new)
        return len(new)
    for p in pages:
        try:
            add(fetch(p))
        except Exception as ex:
            print(key, "lijstpagina mislukt", p, ex)
    if key in PAGED:
        first, last = PAGED[key]
        for n in range(first, last + 1):
            try:
                if not add(fetch(pages[0] + ("&" if "?" in pages[0] else "?") + "page=" + str(n))): break
            except Exception:
                break
            time.sleep(0.5)
    if key in SITEMAP:
        try:
            sm = fetch(SITEMAP[key]); locs = re.findall(r"<loc>\s*([^<\s]+)\s*</loc>", sm)
            for sub in [l for l in locs if l.endswith(".xml")][:20]:
                locs += re.findall(r"<loc>\s*([^<\s]+)\s*</loc>", fetch(sub))
            for l in locs:
                if key == "reflektor": l = l.replace("reflektor.be/concert/", "reflektor.be/nl/concert/")   # Nederlandstalige pagina
                if re.search(pat, l) and l not in urls: urls.append(l)
        except Exception as ex:
            print(key, "sitemap mislukt", ex)
    return _from_urls(key, urls, strip, limit=250)


def ab(): return _site("ab")
def botanique(): return _site("botanique")
def trix(): return _site("trix")
def roma(): return _site("roma")
def depot(): return _site("depot")
def ha(): return _site("ha")
def kreun(): return _site("kreun")
def n9(): return _site("n9")
def casino(): return _site("casino")
def reflektor(): return _site("reflektor")
def bos(): return _site("bos")
def vierad(): return stager("vierad", "muziekclub4ad.stager.co", "Diksmuide")


# --- grote zalen van be•at (AFAS Dome, ex-Sportpaleis; Lotto Arena; Vorst Nationaal) -------------------------------
# De sites sturen eerst door naar een stille aanmeldstap en verwachten dan een cookie terug, net als een browser.
# Alle evenementpagina's staan in de sitemap; alleen evenementen met het genre 'concert' tellen mee (geen shows of sport).
BEAT = {"afasdome": ("https://www.afas-dome.be/sitemap.xml", r"^https://www\.afas-dome\.be/evenement/[^/]+$"),
        "lottoarena": ("https://www.lotto-arena.be/sitemap.xml", r"^https://www\.lotto-arena\.be/evenement/[^/]+$"),
        "vorst": ("https://www.forest-national.be/sitemap.xml", r"^https://www\.vorst-nationaal\.be/nl/evenement/[^/]+$")}


def _beat(key):
    import http.cookiejar, json, os, urllib.request
    from datetime import date, datetime, timedelta
    from zoneinfo import ZoneInfo
    op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    def get(u):
        req = urllib.request.Request(u, headers={"User-Agent": UA, "Accept-Language": "nl,en;q=0.8"})
        with op.open(req, timeout=40) as r:
            return r.read().decode("utf-8", "replace")
    path = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "data", "beat_cache.json")
    try: cache = json.load(open(path, encoding="utf-8"))
    except Exception: cache = {}
    sm, pat = BEAT[key]
    urls = [u for u in re.findall(r"<loc>\s*([^<\s]+)\s*</loc>", get(sm)) if re.match(pat, u)]
    if not urls: raise RuntimeError("geen evenementen in de sitemap")
    today = date.today().isoformat(); stale = (date.today() - timedelta(days=3)).isoformat()
    out = []
    for u in urls:
        c = cache.get(u)
        if not c or c.get("at", "") < stale:
            try:
                p = get(u)
            except Exception as ex:
                print(key, "pagina mislukt", u, ex); continue
            evs = []
            if '"g-concert"' in p:
                for o in ld_events(p):
                    try:
                        dt = datetime.fromisoformat(o["startDate"].replace("Z", "+00:00")).astimezone(ZoneInfo("Europe/Brussels"))
                    except Exception:
                        continue
                    evs.append([dt.date().isoformat(), dt.strftime("%H:%M"), html.unescape(o.get("name", "")), sold_from_offers(o)])
            c = cache[u] = {"at": today, "ev": evs}
            time.sleep(0.7)
        for d, t, n, s in c["ev"]:
            if d >= today and n: out.append(ev(key, d, n, u, t, sold=s))
    live = set(urls)
    cache = {u: c for u, c in cache.items() if u in live or not any(re.match(p2, u) for _, p2 in BEAT.values())}
    json.dump(cache, open(path, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    return out


def afasdome(): return _beat("afasdome")
def lottoarena(): return _beat("lottoarena")
def vorst(): return _beat("vorst")


def olt():   # Openluchttheater Rivierenhof, Antwerpen: zomerzaal, buiten het seizoen staat er niets op de agenda
    out = []
    for e in _site("olt"):
        out.append(e)
        try:
            p = fetch(e["u"])
        except Exception as ex:
            print("olt: pagina mislukt", e["u"], ex); continue
        i = p.find("event__title")
        near = p[i:].split("events-soon")[0] if i >= 0 else ""   # zonder de gerelateerde concerten onderaan
        near = re.sub(r"<[^>]+>", " ", re.sub(r"(?s)<(script|style).*?</\1>", " ", near))
        e["s"] = bool(re.search(r"wachtlijst", near, re.I))   # 'uitverkocht' staat ook in gewone teksten
        # extra avonden staan op dezelfde pagina: elke dag apart in de agenda
        for d in sorted(set(re.findall(r'"startDate"\s*:\s*"(\d{4}-\d\d-\d\d)', p)) - {e["d"]}):
            out.append({**e, "d": d})
        time.sleep(0.5)
    return out
