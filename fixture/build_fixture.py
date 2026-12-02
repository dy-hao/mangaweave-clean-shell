# -*- coding: utf-8 -*-
"""生成两套结构不同的本地漫画站点（siteA/siteB），用于端到端演示与实测。
图片由 make_images.ps1 预先用 GDI+ 生成到 fixture/_images。"""
import json
import os
import shutil

BASE = os.path.dirname(os.path.abspath(__file__))
IMG_SRC = os.path.join(BASE, "_images")

WORKS = [
    {
        "id": 1001,
        "idB": 2001,
        "title": "星海拾荒者",
        "author": "星尘工作室",
        "desc": "在被废弃的轨道带上，少年靠打捞旧时代飞船残骸为生。某天，他从一块黑色舱板里听见了来自星海深处的心跳。",
        "colors": ((28, 32, 74), (96, 88, 200), (255, 154, 123)),
    },
    {
        "id": 1002,
        "idB": 2002,
        "title": "夜行列车",
        "author": "白川灯",
        "desc": "午夜零点整，站台会多出一班没有终点的列车。售票员说，只有带着遗憾的人才能看见它。",
        "colors": ((16, 20, 28), (54, 74, 110), (156, 140, 255)),
    },
    {
        "id": 1003,
        "idB": 2003,
        "title": "机械之心",
        "author": "零号工坊",
        "desc": "会修钟表的少女捡到一颗仍在跳动的机械心脏。它记得上一任主人的名字，也记得那场大火。",
        "colors": ((34, 24, 20), (150, 84, 52), (255, 196, 102)),
    },
    {
        "id": 1004,
        "idB": 2004,
        "title": "雾都侦探",
        "author": "灰隼",
        "desc": "雾把整座城市切成碎片。侦探事务所的第三块玻璃上，写着委托人从不曾说出口的真相。",
        "colors": ((22, 28, 30), (72, 96, 96), (178, 220, 208)),
    },
    {
        "id": 1005,
        "idB": 2005,
        "title": "白鲸计划",
        "author": "深蓝档案",
        "desc": "海底实验站失联第七十二小时，救援队收到了一段鲸歌——那是人类从未录入过的频率。",
        "colors": ((10, 30, 48), (30, 96, 138), (122, 214, 255)),
    },
    {
        "id": 1006,
        "idB": 2006,
        "title": "夏日回声",
        "author": "南风信箱",
        "desc": "老式收音机只在一个频道有声音。女孩调了整整一个夏天，终于听见了十年前自己的回答。",
        "colors": ((48, 30, 42), (168, 84, 108), (255, 196, 160)),
    },
]

CHAPTERS = ["第 1 话 起航", "第 2 话 迷雾", "第 3 话 裂痕", "第 4 话 回声", "第 5 话 黎明"]
PAGES_PER_CHAPTER = 3

HEAD = '<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">'



def site_a_index(works):
    items = []
    for w in works:
        items.append(
            f'<li class="book-item"><a href="/book/{w["id"]}.html" title="{w["title"]}">'
            f'<img data-src="/img/cover{w["n"]}.jpg" src="/img/cover{w["n"]}.jpg" alt="{w["title"]}">'
            f'<span class="book-title">{w["title"]}</span>'
            f'<span class="book-author">{w["author"]}</span></a></li>'
        )
    return f'''<!doctype html><html><head>{HEAD}<title>星尘漫画 - 在线漫画</title></head>
<body><header><h1>星尘漫画</h1>
<form action="/search" method="get"><input type="text" name="q" placeholder="搜索漫画"><button>搜索</button></form>
</header><ul class="book-list">
{"".join(items)}
</ul><footer>星尘漫画 · 本地 fixture</footer></body></html>'''


def site_b_index(works):
    items = []
    for w in works:
        items.append(
            f'<div class="manga-item"><a href="/comic/{w["idB"]}" title="{w["title"]}">'
            f'<img src="/img/cover{w["n"]}.jpg" data-src="/img/cover{w["n"]}.jpg" alt="{w["title"]}">'
            f'<h3>{w["title"]}</h3><p>{w["author"]}</p></a></div>'
        )
    return f'''<!doctype html><html><head>{HEAD}<title>云海漫画</title></head>
<body><div class="top"><h1>云海漫画</h1>
<form action="/search.php" method="get"><input type="text" name="keyword" placeholder="搜作品"><button type="submit">搜索</button></form>
</div><section class="grid">
{"".join(items)}
</section></body></html>'''


def site_a_detail(w):
    chapters = "".join(
        f'<a href="/read/{w["id"]}-{i + 1}.html"><span>{name}</span></a>'
        for i, name in enumerate(CHAPTERS)
    )
    return f'''<!doctype html><html><head>{HEAD}<title>{w["title"]} - 星尘漫画</title></head>
<body><h1>{w["title"]}</h1>
<div class="book-cover"><img src="/img/cover{w["n"]}.jpg" alt="{w["title"]}"></div>
<div class="author"><a href="/author/{w["id"]}">{w["author"]}</a></div>
<div class="tags"><a>科幻</a><a>连载中</a></div>
<div class="intro">{w["desc"]}</div>
<div class="chapters">{chapters}</div>
</body></html>'''


def site_b_detail(w):
    chapters = "".join(
        f'<a href="/read/{w["idB"]}-{i + 1}.html">{name}</a>'
        for i, name in enumerate(CHAPTERS)
    )
    return f'''<!doctype html><html><head>{HEAD}<title>{w["title"]} - 云海漫画</title></head>
<body><h1>{w["title"]}</h1>
<div class="detail-cover"><img src="/img/cover{w["n"]}.jpg" alt="{w["title"]}"></div>
<div class="authorname"><a href="#">{w["author"]}</a></div>
<div class="summary">{w["desc"]}</div>
<div class="chapter-list">{chapters}</div>
</body></html>'''


def chapter_page(w, chapter_index, site):
    imgs = "".join(
        f'<img class="page-image" src="/img/page{w["n"]}-{p + 1}.jpg">'
        for p in range(PAGES_PER_CHAPTER)
    )
    wrapper = "reader" if site == "A" else "gallery"
    label = "星尘漫画" if site == "A" else "云海漫画"
    return f'''<!doctype html><html><head>{HEAD}<title>{w["title"]} {CHAPTERS[chapter_index]} - {label}</title></head>
<body><h2>{w["title"]} · {CHAPTERS[chapter_index]}</h2>
<div class="{wrapper}">{imgs}</div>
<p class="foot">本页由漫画织本地 fixture 提供</p></body></html>'''


def search_page(site, works, keyword):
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
    return f'''<!doctype html><html><head>{HEAD}<title>搜索 {keyword} - {label}</title></head>
<body><h1>「{keyword}」的搜索结果</h1>{inner}</body></html>'''


def build_site(root, site):
    if os.path.isdir(root):
        shutil.rmtree(root)
    os.makedirs(os.path.join(root, "img"))
    os.makedirs(os.path.join(root, "book"), exist_ok=True)
    os.makedirs(os.path.join(root, "comic"), exist_ok=True)
    os.makedirs(os.path.join(root, "read"), exist_ok=True)

    works = []
    for i, w in enumerate(WORKS):
        item = dict(w)
        item["n"] = i + 1
        works.append(item)

    label = "星尘漫画" if site == "A" else "云海漫画"

    for w in works:
        shutil.copy(os.path.join(IMG_SRC, f'cover{w["n"]}.jpg'), os.path.join(root, "img", f'cover{w["n"]}.jpg'))

    for w in works:
        for p in range(1, PAGES_PER_CHAPTER + 1):
            shutil.copy(
                os.path.join(IMG_SRC, f'page{w["n"]}-{p}.jpg'),
                os.path.join(root, "img", f'page{w["n"]}-{p}.jpg'),
            )

    index_html = site_a_index(works) if site == "A" else site_b_index(works)
    with open(os.path.join(root, "index.html"), "w", encoding="utf-8") as f:
        f.write(index_html)

    for w in works:
        if site == "A":
            path = os.path.join(root, "book", f'{w["id"]}.html')
            html = site_a_detail(w)
        else:
            path = os.path.join(root, "comic", f'{w["idB"]}.html')
            html = site_b_detail(w)
        with open(path, "w", encoding="utf-8") as f:
            f.write(html)

        for ci in range(len(CHAPTERS)):
            if site == "A":
                page_path = os.path.join(root, "read", f'{w["id"]}-{ci + 1}.html')
            else:
                page_path = os.path.join(root, "read", f'{w["idB"]}-{ci + 1}.html')
            with open(page_path, "w", encoding="utf-8") as f:
                f.write(chapter_page(w, ci, site))

    # 供动态搜索使用的元数据（不含渲染字段）
    meta = [
        {
            "id": w["id"],
            "idB": w["idB"],
            "n": w["n"],
            "title": w["title"],
            "author": w["author"],
        }
        for w in works
    ]
    with open(os.path.join(root, "works.json"), "w", encoding="utf-8") as f:
        json.dump(meta, f, ensure_ascii=False, indent=2)


if __name__ == "__main__":
    build_site(os.path.join(BASE, "siteA"), "A")
    build_site(os.path.join(BASE, "siteB"), "B")
    print("fixture built:", os.path.join(BASE, "siteA"), os.path.join(BASE, "siteB"))
