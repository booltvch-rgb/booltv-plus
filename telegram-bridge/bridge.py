#!/usr/bin/env python3
"""Private, read-only Telegram video library for your own authorized files.
Only explicitly selected dialogs are read. No global search, forwarding or uploading.
Run behind a trusted HTTPS reverse proxy or provide a TLS certificate/key.
"""
import argparse
import asyncio
import hashlib
import hmac
import json
import os
import re
import secrets
import ssl
from pathlib import Path

from aiohttp import web
from telethon import TelegramClient, utils
from telethon.tl.types import DocumentAttributeFilename, DocumentAttributeVideo

RANGE = re.compile(r"bytes=(\d*)-(\d*)$")
EPISODE = re.compile(r"(?i)(?<![a-z0-9])S(\d{1,2})[ ._-]*E(\d{1,3})(?!\d)")
FILE_EXT = re.compile(r"(?i)\.(mp4|mkv|mov|webm|avi|m4v)$")


def byte_range(value, size):
    if not value:
        return 0, size - 1, False
    m = RANGE.fullmatch(value)
    if not m or not any(m.groups()) or size <= 0:
        raise ValueError("Invalid range")
    a, b = m.groups()
    if not a:
        length = int(b)
        if length <= 0:
            raise ValueError("Invalid suffix")
        return max(0, size - length), size - 1, True
    start, end = int(a), min(int(b), size - 1) if b else size - 1
    if start > end or start >= size:
        raise ValueError("Invalid range")
    return start, end, True


def video_entry(message, chat_id):
    doc = message.document
    if not doc or message.noforwards or not doc.mime_type.startswith("video/") or doc.size <= 0:
        return None
    video = next((a for a in doc.attributes if isinstance(a, DocumentAttributeVideo)), None)
    if video is not None and video.round_message:
        return None
    filename = next((a.file_name for a in doc.attributes if isinstance(a, DocumentAttributeFilename)), "")
    # Prefer the user's supplied caption or filename, never a guessed external match.
    caption = (message.message or "").strip().splitlines()
    title = FILE_EXT.sub("", filename).replace("_", " ").strip()
    if caption and caption[0].strip():
        title = caption[0].strip()
    title = title[:240] or f"Video {message.id}"
    episode = EPISODE.search(title) or EPISODE.search(filename)
    series = ""
    season = number = 0
    if episode:
        source = title if EPISODE.search(title) else filename
        series = re.sub(r"[._]+", " ", source[:episode.start()]).strip(" -.")[:160]
        season, number = int(episode[1]), int(episode[2])
        if not series or number <= 0:
            series = ""
    key = hashlib.sha256(f"{chat_id}:{message.id}".encode()).hexdigest()[:32]
    return {"id": key, "document": str(doc.id), "title": title, "series": series,
            "season": season, "episode": number, "size": doc.size, "mime": doc.mime_type,
            "height": int(video.h if video else 0), "duration": int(video.duration if video else 0)}


async def serve(args):
    os.umask(0o077)
    data = Path(args.data).expanduser()
    data.mkdir(parents=True, exist_ok=True, mode=0o700)
    api_id, api_hash = os.environ.get("TG_API_ID"), os.environ.get("TG_API_HASH")
    if not api_id or not api_hash:
        raise SystemExit("Set TG_API_ID and TG_API_HASH from my.telegram.org before running.")
    token_file = data / "bridge-token"
    if not token_file.exists():
        token_file.write_text(secrets.token_urlsafe(48), encoding="utf-8")
    token = token_file.read_text(encoding="utf-8").strip()
    if len(token) < 32:
        raise SystemExit("Bridge token is too short; remove the token file and restart.")
    client = TelegramClient(str(data / "telegram"), int(api_id), api_hash)
    await client.start()  # Interactive login/2FA on this computer, never on a remote service.
    peers = []
    for selected in args.chat or ["me"]:
        # A supplied ID or username is used only as an explicit, local allowlist entry.
        ent = await client.get_entity(int(selected) if re.fullmatch(r"-?\d+", selected) else selected)
        if getattr(ent, "noforwards", False):
            continue
        peers.append((utils.get_peer_id(ent), ent))
    if not peers:
        await client.disconnect()
        raise SystemExit("No permitted dialogs selected.")
    index = {}
    entries = []
    lock = asyncio.Lock()

    @web.middleware
    async def authorize(request, handler):
        if not hmac.compare_digest(request.headers.get("Authorization", ""), "Bearer " + token):
            raise web.HTTPUnauthorized()
        response = await handler(request)
        return response

    async def catalog(request):
        nonlocal index, entries
        async with lock:
            next_index, rows = {}, []
            for peer_id, peer in peers:
                # Bounded per-dialog history; do not fetch chats outside the explicit list.
                async for message in client.iter_messages(peer, limit=args.limit):
                    row = video_entry(message, peer_id)
                    if row:
                        rows.append(row)
                        next_index[row["id"]] = (peer, message.id, row["document"])
            index, entries = next_index, rows
        return web.json_response({"version": 1, "items": entries}, headers={"Cache-Control": "no-store"})

    async def stream(request):
        info = index.get(request.match_info["id"])
        if not info:
            raise web.HTTPNotFound()
        peer, mid, expected_document = info
        message = await client.get_messages(peer, ids=mid)
        row = video_entry(message, utils.get_peer_id(peer)) if message else None
        if not row or row["document"] != expected_document:
            raise web.HTTPNotFound()
        size = row["size"]
        try:
            start, end, partial = byte_range(request.headers.get("Range"), size)
        except ValueError:
            raise web.HTTPRequestRangeNotSatisfiable(headers={"Content-Range": f"bytes */{size}"})
        remaining = end - start + 1
        headers = {"Content-Type": row["mime"], "Content-Length": str(remaining),
                   "Accept-Ranges": "bytes", "Cache-Control": "private, no-store"}
        if partial:
            headers["Content-Range"] = f"bytes {start}-{end}/{size}"
        response = web.StreamResponse(status=206 if partial else 200, headers=headers)
        await response.prepare(request)
        if request.method == "HEAD":
            return response
        try:
            async for chunk in client.iter_download(message.media, offset=start, file_size=size,
                                                    request_size=512 * 1024):
                data = chunk[:remaining]
                await response.write(data)
                remaining -= len(data)
                if remaining <= 0:
                    break
            await response.write_eof()
        except (ConnectionResetError, asyncio.CancelledError):
            pass
        return response

    app = web.Application(middlewares=[authorize], client_max_size=1024)
    app.router.add_get("/v1/catalog", catalog)
    app.router.add_get(r"/v1/video/{id:[0-9a-f]{32}}", stream)
    runner = web.AppRunner(app, access_log=None)
    await runner.setup()
    context = None
    if args.cert and args.key:
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        context.minimum_version = ssl.TLSVersion.TLSv1_2
        context.load_cert_chain(args.cert, args.key)
    elif args.host not in ("127.0.0.1", "::1", "localhost"):
        raise SystemExit("Non-loopback connections require TLS. Use --cert and --key.")
    site = web.TCPSite(runner, args.host, args.port, ssl_context=context)
    await site.start()
    print("Private Telegram bridge running. Token file:", token_file)
    print("Use its trusted HTTPS URL and the token in BoolTV Plus settings.")
    try:
        await asyncio.Event().wait()
    finally:
        await runner.cleanup()
        await client.disconnect()


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--data", default="~/.booltv-telegram")
    p.add_argument("--chat", action="append", help="Explicit permitted dialog ID/username; defaults to Saved Messages (me).")
    p.add_argument("--limit", type=int, default=500, choices=range(1, 2001), metavar="1..2000")
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--port", type=int, default=8765)
    p.add_argument("--cert")
    p.add_argument("--key")
    asyncio.run(serve(p.parse_args()))
