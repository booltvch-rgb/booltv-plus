"""Read-only public catalog check. Do not log signed media URLs."""
import json, urllib.request, urllib.parse
BASE="https://israel-tv.israeltv2.workers.dev"
def get(path):
    with urllib.request.urlopen(urllib.request.Request(BASE+path,headers={"User-Agent":"BoolTVPlus catalog smoke check"}),timeout=15) as r:
        return json.load(r)
def norm(s):
    return ''.join(c for c in s if c.isalnum())
try:
    items=get("/catalog/series/iltv_reshet13/search="+urllib.parse.quote("ווארט")+".json").get("metas",[])
    show=next(x for x in items if norm(x.get("name",""))==norm("ווארט"))
    meta=get("/meta/series/"+urllib.parse.quote(show["id"],safe="")+".json")["meta"]
    videos=meta.get("videos",[])
    print("VORT found:",show["id"],"seasons:",sorted(set(v.get("season",0) for v in videos)),"episodes:",len(videos))
    latest=max(videos,key=lambda v:(v.get("season",0),v.get("episode",0)))
    streams=get("/stream/series/"+urllib.parse.quote(latest["id"],safe="")+".json").get("streams",[])
    urls=[x["url"] for x in streams if x.get("url","").startswith("https://")]
    print("VORT newest:",latest.get("season"),latest.get("episode"),"direct stream references:",len(urls))
    if not urls: print("::warning::Provider did not return a direct source for the newest Vort episode.")
except Exception as e:
    print("::warning::Vort catalog verification unavailable: "+type(e).__name__)
