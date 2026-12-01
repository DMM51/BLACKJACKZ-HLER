import glob, os, traceback
from huggingface_hub import list_repo_files, hf_hub_download
from ultralytics import YOLO

repos = ["sroot/yolo11s-playing-cards-detector", "sroot/lgd-cards-gen1", "sroot/lgd-cards-gen4", "koolguy06/playing-cards"]
# Nur echte Karten-Fotos (Wikimedia Commons), keine Stream-Ausschnitte
imgs = sorted(glob.glob("real/*"))
os.makedirs("out", exist_ok=True)
lines = []
for repo in repos:
    tag = repo.split("/")[1]
    try:
        files = list_repo_files(repo)
        pts = [f for f in files if f.endswith(".pt")]
        lines.append(f"## {repo} files={files}")
        if not pts:
            continue
        model = YOLO(hf_hub_download(repo, pts[0]))
        for img in imgs:
            for sz in (640, 1280):
                r = model.predict(img, imgsz=sz, conf=0.10, verbose=False)[0]
                det = sorted([(r.names[int(c)], round(float(s), 2)) for c, s in zip(r.boxes.cls, r.boxes.conf)], key=lambda x: -x[1])
                lines.append(f"{tag} {os.path.basename(img)} imgsz={sz} n={len(det)} {det[:20]} speed={r.speed}")
                if sz == 1280:
                    r.save(filename=f"out/{tag}_{os.path.basename(img)}")
    except Exception:
        lines.append(f"{repo} ERROR {traceback.format_exc()[-800:]}")
open("out/results.txt", "w").write("\n".join(lines) + "\n")
print("\n".join(lines))
