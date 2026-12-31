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
    r"^\s*https?://(?:www\.)?creativecommons\.org/(?:licenses|publicdomain)/|creative commons|public domain|\bcc[ -]?0\b|\bcc[ -]?by\b", re.IGNORECASE
)
# Prefer plain AAC in MP4 where a site offers it, then any audio-only stream, then a muxed fallback.
FORMAT = (
    "bestaudio[protocol=https][ext=m4a]/bestaudio[protocol=https]/best[protocol=https][acodec!=none]"
)
LOOKUP_FAILED = "Couldn't read that link. The site may not be supported."


class Refused(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def is_open(licence):
    return bool(isinstance(licence, str) and OPEN.search(licence))


def text(value):
    return value.strip() if isinstance(value, str) and value.strip() else None


def look_up(url):
    options = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "playlist_items": "1",
        "socket_timeout": 15,
        "retries": 2,
        "fragment_retries": 2,
        "extractor_retries": 1,
        "format": FORMAT,
        "cachedir": False,
        # The generic extractor would fetch any address it's given, including private ones.
        "allowed_extractors": ["default", "-generic"],
    }
    with yt_dlp.YoutubeDL(options) as ydl:
        info = ydl.extract_info(url, download=False)
    return first_track(info)


def first_track(info):
    if not isinstance(info, dict):
        return {}
    entries = info.get("entries")
    if entries is None:
        return info
    if isinstance(entries, dict):
        entries = [entries]
    track = next((entry for entry in entries if isinstance(entry, dict)), None) or {}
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
    except TimeoutError as error:
        print("lookup timed out:", error)
        raise Refused(422, "That site took too long to answer. Try again.") from error
    except Exception as error:
        print("lookup failed:", error)
        raise Refused(422, LOOKUP_FAILED) from error
    if not isinstance(info, dict):
        raise Refused(422, LOOKUP_FAILED)
    licence = text(info.get("license"))
    if not is_open(licence):
        raise Refused(403, "This recording isn't marked with an open licence, so it can't be added.")
    stream = text(info.get("url")) or ""
    if not stream.startswith("https://"):
        raise Refused(422, "There's no audio at that link the app can play.")
    if "ip" in parse_qs(urlsplit(stream).query):
        raise Refused(422, "This site only lets the computer that looked a track up play it.")
    duration = info.get("duration")
    if not isinstance(duration, (int, float)) or isinstance(duration, bool) or duration < 0:
        duration = None
    return {
        "page": text(info.get("webpage_url")) or link,
        "title": text(info.get("track")) or text(info.get("title")),
        "artist": text(info.get("artist")) or text(info.get("creator")) or text(info.get("uploader")),
        "art": text(info.get("thumbnail")),
        "duration": duration,
        "licence": licence,
        "stream": stream,
    }


def signed_in(authorization):
    """Keeps this from becoming an open lookup service for the whole internet."""
    if not authorization or not isinstance(authorization, str) or len(authorization) > 8192:
        return False
    site = os.environ.get("SITE_URL") or "https://" + (
        os.environ.get("VERCEL_PROJECT_PRODUCTION_URL") or os.environ.get("VERCEL_URL") or ""
    )
    request = urllib.request.Request(site.rstrip("/") + "/api/me", headers={"Authorization": authorization})
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            return response.status == 200
    except (OSError, ValueError):
        return False


class handler(BaseHTTPRequestHandler):
    def do_POST(self):
        try:
            if not signed_in(self.headers.get("Authorization")):
                raise Refused(401, "Sign in to add music from a link")
            raw_length = self.headers.get("Content-Length")
            try:
                size = int(raw_length or 0)
            except ValueError:
                raise Refused(400, "Invalid request")
            if size < 0 or size > 4096:
                raise Refused(400, "Invalid request")
            raw = self.rfile.read(size) if size else b"{}"
            body = json.loads(raw or b"{}")
            self.reply(200, resolve(body.get("url") if isinstance(body, dict) else None))
        except Refused as refusal:
            self.reply(refusal.status, {"message": str(refusal)})
        except (ValueError, UnicodeDecodeError):
            self.reply(400, {"message": "Invalid request"})
        except Exception as error:
            print("resolve handler failed:", error)
            self.reply(500, {"message": "Something went wrong on the server. Try again."})

    def reply(self, status, body):
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        try:
            self.wfile.write(data)
        except OSError:
            pass
