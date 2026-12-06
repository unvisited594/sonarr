"""Синхронизация с Sonar на телефоне: лайки и свои плейлисты.

Телефон приходит на сервер пульта (/api/library, тот же ключ из ссылки) и присылает свои лайки и
плейлисты; ПК добавляет к себе то, чего у него нет, и отвечает объединённой медиатекой — телефон
тоже берёт себе недостающее. Ничего не удаляется: удалённый на одном устройстве трек остаётся на
другом, пока его не уберут и там.

Один и тот же трек с разных устройств узнаётся по ключу norm(): у YouTube Music — id видео, у
SoundCloud — ссылка без хвоста (у ПК id числовой, у телефона id — ссылка), у остальных — сервис и id.
Вызывается только в главном потоке (через Remote.call).
"""
import re
import time
import uuid

FIELDS = ("id", "title", "artist", "duration_ms", "artwork_url", "service_id", "permalink")
SERVICES = {"ytmusic", "soundcloud", "yandex", "navidrome", "deezer", "spotify"}
MAX_TRACKS = 5000


def norm(e: dict) -> tuple:
    sid, tid = e.get("service_id"), str(e.get("id") or "")
    if sid == "ytmusic":
        m = re.search(r"[?&]v=([\w-]{11})", tid)
        return sid, m.group(1) if m else tid
    if sid == "soundcloud":
        link = e.get("permalink") or tid
        return sid, link.split("?")[0].rstrip("/").lower()
    return sid, tid


def clean(e: dict) -> dict | None:
    """Только известные поля и сервисы, строки ограниченной длины: данные пришли по сети."""
    if not isinstance(e, dict) or e.get("service_id") not in SERVICES or not e.get("id") or not e.get("title"):
        return None
    out = {}
    for k in FIELDS:
        v = e.get(k)
        if k == "duration_ms":
            try:
                out[k] = max(0, int(v or 0))
            except (TypeError, ValueError):
                out[k] = 0
        else:
            out[k] = str(v)[:500] if v is not None else None
    return out


def _slim(e: dict) -> dict:
    return {k: e.get(k) for k in FIELDS}


def export(win) -> dict:
    likes = [_slim(e) for e in win.likes.entries]
    playlists = [{"id": p["id"], "title": p["title"], "tracks": [_slim(t) for t in p.get("tracks", [])]}
                 for p in win.playlists.entries if not p.get("smart") and not str(p.get("id", "")).startswith("smart-")]
    return {"likes": likes, "playlists": playlists}


def merge(win, data: dict) -> dict:
    data = data if isinstance(data, dict) else {}
    added_likes = added_tracks = 0
    likes = win.likes
    known = {norm(e) for e in likes.entries}
    for raw in (data.get("likes") or [])[:MAX_TRACKS]:
        e = clean(raw)
        if e is None or norm(e) in known:
            continue
        known.add(norm(e))
        e["liked_at"] = time.time()
        e["raw"] = {}
        likes.entries.append(e)
        likes._keys.add((e["service_id"], e["id"]))
        added_likes += 1
    if added_likes:
        likes._touch()

    store = win.playlists
    for p in (data.get("playlists") or [])[:200]:
        if not isinstance(p, dict) or not str(p.get("title") or "").strip():
            continue
        pid = str(p.get("id") or "")[:40]
        title = str(p["title"]).strip()[:120]
        if pid.startswith("smart-"):
            continue
        mine = store.get(pid) if pid else None
        if mine is None:
            mine = next((x for x in store.entries if not x.get("smart") and x["title"].lower() == title.lower()), None)
        if mine is None:
            mine = {"id": pid or uuid.uuid4().hex[:12], "title": title, "created_at": time.time(), "tracks": []}
            store.entries.append(mine)
        have = {norm(t) for t in mine["tracks"]}
        for raw in (p.get("tracks") or [])[:MAX_TRACKS]:
            e = clean(raw)
            if e is None or norm(e) in have:
                continue
            have.add(norm(e))
            e["raw"] = {}
            mine["tracks"].append(e)
            added_tracks += 1
    store._touch()
    result = export(win)
    result["added"] = {"likes": added_likes, "playlist_tracks": added_tracks}
    return result
