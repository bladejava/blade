"""examples/photo's page for the homepage: photos/ -> small pictures, then cutout.js, cutout.css and the HTML in both languages -> out/. uv run --with pillow build.py [worktree]"""
import json, pathlib, subprocess, sys, hashlib
from PIL import Image
C = pathlib.Path(__file__).resolve().parent; OUT = C/'out'; OUT.mkdir(exist_ok=True); small, photos = {}, []
def put(name, im, width, quality):
    f = OUT/f'{name}.avif'; im.resize((width, round(width * im.height / im.width)), Image.LANCZOS).save(f, quality=quality, speed=2); return keep(f)
def keep(f): return f'/m/a/{f.stem}.{hashlib.sha256(f.read_bytes()).hexdigest()[:8]}{f.suffix}'
for i, name in enumerate(('dog', 'boots', 'chair')):
    files = C/f'photos/{name}.jpg', C/f'photos/{name}.png'; url = [keep(f) for f in files]
    for f, u, kind in zip(files, url, ('', '-cut')):
        im = Image.open(f); im = im.convert('RGBA' if kind else 'RGB'); small[u] = dict(mob=put(name + kind + '-mob', im, 680, 36), page=put(name + kind, im, 960, 42), big=put(name + kind + '-big', im, 1440, 44), thumb=put(name + kind + '-thumb', im, 120, 48))
        (OUT/f.name).write_bytes(f.read_bytes())
    upload = lambda f, u, type: dict(id=f.stem, name=f.name, type=type, size=f.stat().st_size, url=u)
    photos.append(dict(id=-1 - i, original=upload(files[0], url[0], 'image/jpeg'), cutout=upload(files[1], url[1], 'image/png')))
(OUT/'pictures.json').write_text(json.dumps(dict(small=small, account=dict(left=3, packPhotos=20, packCents=500, canBuy=False, photos=photos))))
W = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else pathlib.Path(__file__).resolve().parents[2])/'examples'  # the code the homepage shows
for f in ('photo/src/main/java/photo/Photos.java', 'photo/src/main/resources/db/001-start.sql', 'photo/web/src/app.tsx', 'helper/src/main/java/helper/Support.java'): (C/'../src/photo'/pathlib.Path(f).name).write_bytes((W/f).read_bytes())
subprocess.run(['node', C/'build.mjs', *sys.argv[1:]], check=True)
