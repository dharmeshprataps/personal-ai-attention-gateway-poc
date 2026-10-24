#!/usr/bin/env python3
"""Download the public image displayed by each supplied Instagram post URL.

For a carousel, pass each item URL (not only the parent carousel URL).
Only use with content you own or are authorized to save.
"""

from __future__ import annotations

import argparse
import html
import re
import sys
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import urlparse
from urllib.request import Request, urlopen


USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 Safari/537.36"
IMAGE_URL = re.compile(r"https://[^\"'<>\\\s]+(?:cdninstagram\.com|fbcdn\.net)/[^\"'<>\\\s]+")
SHORTCODE = re.compile(r"/(?:p|reel)/([A-Za-z0-9_-]+)")


class OpenGraphImageParser(HTMLParser):
    """Read the primary, uncropped post image advertised by Instagram."""

    def __init__(self) -> None:
        super().__init__()
        self.images: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag.lower() != "meta":
            return
        values = {key.lower(): value for key, value in attrs if value}
        if values.get("property") == "og:image" or values.get("name") == "og:image":
            if values.get("content"):
                self.images.append(values["content"])


def fetch(url: str) -> tuple[bytes, str]:
    request = Request(url, headers={"User-Agent": USER_AGENT, "Referer": "https://www.instagram.com/"})
    with urlopen(request, timeout=30) as response:
        return response.read(), response.headers.get_content_type()


def image_url(post_url: str) -> str:
    page, _ = fetch(post_url)
    source = html.unescape(page.decode("utf-8", errors="replace"))
    source = source.replace(r"\/", "/").replace(r"\u0026", "&")
    parser = OpenGraphImageParser()
    parser.feed(source)
    if parser.images:
        return html.unescape(parser.images[0])
    match = IMAGE_URL.search(source)
    if not match:
        raise RuntimeError("No public image URL was found")
    return html.unescape(match.group(0))


def extension(content_type: str, url: str) -> str:
    if content_type == "image/jpeg":
        return ".jpg"
    if content_type == "image/png":
        return ".png"
    if content_type == "image/webp":
        return ".webp"
    suffix = Path(urlparse(url).path).suffix
    return suffix if suffix in {".jpg", ".jpeg", ".png", ".webp"} else ".jpg"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("urls", nargs="*", help="Public Instagram post or carousel-item URLs")
    parser.add_argument("--url-file", type=Path, help="Text file containing one URL per line")
    parser.add_argument("-o", "--output-dir", default="downloads/instagram-images")
    args = parser.parse_args()
    urls = list(args.urls)
    if args.url_file:
        urls.extend(line.strip() for line in args.url_file.read_text().splitlines() if line.strip() and not line.startswith("#"))
    if not urls:
        parser.error("provide URLs or --url-file")
    output_dir = Path(args.output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)

    failures = 0
    for number, post_url in enumerate(urls, start=1):
        code = SHORTCODE.search(post_url)
        filename_stem = code.group(1) if code else f"image-{number:02d}"
        try:
            url = image_url(post_url)
            data, content_type = fetch(url)
            destination = output_dir / f"{filename_stem}{extension(content_type, url)}"
            destination.write_bytes(data)
            print(destination)
        except Exception as error:  # report every supplied item before failing the batch
            failures += 1
            print(f"ERROR {post_url}: {error}", file=sys.stderr)
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
