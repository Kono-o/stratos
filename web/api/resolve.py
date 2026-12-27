"""Looks up a link with yt-dlp and returns a playable address.

Only recordings the uploader published under Creative Commons, or that are in the
public domain, are returned. Everything else is refused before a stream address leaves this file.
"""

import json
import os
import re
import urllib.request
from http.server import BaseHTTPRequestHandler
from urllib.parse import parse_qs, urlsplit

import yt_dlp

OPEN = re.compile(
    r"^\s*https?://(?:www\.)?creativecommons\.org/(?:licenses|publicdomain)/|creative commons|public domain|\bcc[ -]?0\b|\bcc[ -]by\b", re.IGNORECASE
)
FORMAT = "bestaudio[protocol=https]/best[protocol=https][acodec!=none]"


class Refused(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def is_open(licence):
    return bool(licence and OPEN.search(licence))


def look_up(url):
    options = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "playlist_items": "1",
        "socket_timeout": 15,
        "format": FORMAT,
        "cachedir": False,
        # The generic extractor would fetch any address it's given, including private ones.
        "allowed_extractors": ["default", "-generic"],
    }
    with yt_dlp.YoutubeDL(options) as ydl:
        info = ydl.extract_info(url, download=False)
    return first_track(info)


def first_track(info):
    if info.get("entries") is None:
        return info
    track = next(iter(info["entries"]), None) or {}
    # The Internet Archive puts the licence on the release, and it covers every track on it.
    if info.get("extractor_key") == "ArchiveOrg" and not track.get("license"):
        track["license"] = info.get("license")
    return track


def resolve(link, find=look_up):
    parts = urlsplit(link if isinstance(link, str) else "")
    if parts.scheme != "https" or not parts.hostname or parts.username or len(link) > 1000:
        raise Refused(400, "Enter a full link that starts with https://")
    try:
        info = find(link)
    except yt_dlp.utils.DownloadError as error:
        print("lookup failed:", error)
        raise Refused(422, "Couldn't read that link. The site may not be supported.") from error
    licence = info.get("license")
    if not is_open(licence):
        raise Refused(403, "This recording isn't marked with an open licence, so it can't be added.")
    stream = info.get("url") or ""
    if not stream.startswith("https://"):
        raise Refused(422, "There's no audio at that link the app can play.")
    if "ip" in parse_qs(urlsplit(stream).query):
        raise Refused(422, "This site only lets the computer that looked a track up play it.")
    return {
        "page": info.get("webpage_url") or link,
        "title": info.get("track") or info.get("title"),
        "artist": info.get("artist") or info.get("creator") or info.get("uploader"),
        "art": info.get("thumbnail"),
        "duration": info.get("duration"),
        "licence": licence,
        "stream": stream,
    }


def signed_in(authorization):
    """Keeps this from becoming an open lookup service for the whole internet."""
    site = os.environ.get("SITE_URL") or "https://" + (
        os.environ.get("VERCEL_PROJECT_PRODUCTION_URL") or os.environ.get("VERCEL_URL") or ""
    )
    if not authorization:
        return False
    request = urllib.request.Request(site + "/api/me", headers={"Authorization": authorization})
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status == 200
    except OSError:
        return False


class handler(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            if not signed_in(self.headers.get("Authorization")):
                raise Refused(401, "Sign in to add music from a link")
            size = min(int(self.headers.get("Content-Length") or 0), 4096)
            body = json.loads(self.rfile.read(size) or b"{}")
            self.reply(200, resolve(body.get("url") if isinstance(body, dict) else None))
        except Refused as refusal:
            self.reply(refusal.status, {"message": str(refusal)})
        except ValueError:
            self.reply(400, {"message": "Invalid request"})

    def reply(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
