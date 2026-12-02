# -*- coding: utf-8 -*-
"""同时托管 siteA(8080) 与 siteB(8081)，并处理 /search 与 /search.php 动态搜索。"""
import http.server
import json
import os
import socket
import socketserver
import sys
import threading
import urllib.parse

BASE = os.path.dirname(os.path.abspath(__file__))


def render_results(site, works, keyword):
    if site == "A":
        body = "".join(
            f'<li class="book-item"><a href="/book/{w["id"]}.html" title="{w["title"]}">'
            f'<img data-src="/img/cover{w["n"]}.jpg" src="/img/cover{w["n"]}.jpg">'
            f'<span class="book-title">{w["title"]}</span></a></li>'
            for w in works
        )
        inner = f'<ul class="book-list">{body}</ul>'
        label = "星尘漫画"
    else:
        body = "".join(
            f'<div class="manga-item"><a href="/comic/{w["idB"]}" title="{w["title"]}">'
            f'<img src="/img/cover{w["n"]}.jpg" data-src="/img/cover{w["n"]}.jpg">'
            f'<h3>{w["title"]}</h3></a></div>'
            for w in works
        )
        inner = f'<section class="grid">{body}</section>'
        label = "云海漫画"
    return f'''<!doctype html><html><head><meta charset="utf-8"><title>搜索 {keyword} - {label}</title></head>
<body><h1>「{keyword}」的结果</h1>{inner}</body></html>'''


def make_handler(root, site):
    class Handler(http.server.SimpleHTTPRequestHandler):
        def __init__(self, *args, **kwargs):
            super().__init__(*args, directory=root, **kwargs)

        def guess_type(self, path):
            if str(path).endswith(".html"):
                return "text/html; charset=utf-8"
            return super().guess_type(path)

        def do_GET(self):
            parsed = urllib.parse.urlparse(self.path)
            if parsed.path in ("/search", "/search.php"):
                self.handle_search(parsed)
                return
            # 兼容无扩展名的详情页（/comic/2001 → /comic/2001.html），与真实站点惯例一致
            rel = parsed.path.lstrip("/")
            if rel and not os.path.splitext(rel)[1]:
                if os.path.isfile(os.path.join(root, rel + ".html")):
                    self.path = parsed.path + ".html" + (("?" + parsed.query) if parsed.query else "")
            super().do_GET()

        def handle_search(self, parsed):
            qs = urllib.parse.parse_qs(parsed.query)
            keyword = (qs.get("q") or qs.get("keyword") or [""])[0]
            with open(os.path.join(root, "works.json"), encoding="utf-8") as f:
                works = json.load(f)
            matched = [w for w in works if keyword.lower() in w["title"].lower()] if keyword else []
            data = render_results(site, matched, keyword).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, fmt, *args):
            sys.stdout.write("[%d] %s\n" % (self.server.server_address[1], fmt % args))
            sys.stdout.flush()

    return Handler


class Server(socketserver.ThreadingTCPServer):
    daemon_threads = True
    allow_reuse_address = True
    address_family = socket.AF_INET6

    def server_bind(self):
        self.socket.setsockopt(socket.IPPROTO_IPV6, socket.IPV6_V6ONLY, 0)
        super().server_bind()


def serve(port, site):
    root = os.path.join(BASE, "site" + site)
    handler = make_handler(root, site)
    httpd = Server(("::", port), handler)
    print(f"site{site} serving {root} on http://[::]:{port} (dual-stack)", flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    if len(sys.argv) >= 3:
        serve(int(sys.argv[1]), sys.argv[2])
    else:
        t = threading.Thread(target=serve, args=(8081, "B"), daemon=True)
        t.start()
        serve(8080, "A")
