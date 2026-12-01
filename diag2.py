"""Nachbau der Android-Pipeline (Band -> Eingabe 32er-Raster, oben links, grau) mit dem gen4-ONNX."""
import glob, json, os, numpy as np, onnx, onnxruntime as ort
from PIL import Image
from huggingface_hub import hf_hub_download
mp = hf_hub_download("sroot/lgd-cards-gen4", "model.onnx")
classes = json.load(open(hf_hub_download("sroot/lgd-cards-gen4", "model.classes.json")))
if isinstance(classes, dict):
    classes = [classes[k] for k in sorted(classes, key=lambda k: int(k))]
m = onnx.load(mp)
dims = [[d.dim_value or d.dim_param for d in i.type.tensor_type.shape.dim] for i in m.graph.input]
sess = ort.InferenceSession(mp, providers=["CPUExecutionProvider"])
lines = [f"gen4 input dims {dims}, classes {len(classes)}"]
def detect(img, zone=0.4, targetW=960, conf=0.35):
    W, H = img.size
    top = int(min(max(zone * H - 0.25 * H, 0), H - 1)); bottom = int(min(max(zone * H + 0.35 * H, top + 1), H))
    bw, bh = W, bottom - top
    s = min(targetW / bw, targetW * 2 / bh)
    inW = max(32, (int(bw * s + 31) // 32) * 32); inH = max(32, (int(bh * s + 31) // 32) * 32)
    crop = img.crop((0, top, W, bottom)).resize((min(inW, round(bw * s)), min(inH, round(bh * s))), Image.BILINEAR)
    canvas = Image.new("RGB", (inW, inH), (114, 114, 114)); canvas.paste(crop, (0, 0))
    x = np.asarray(canvas, dtype=np.float32).transpose(2, 0, 1)[None] / 255.0
    o = sess.run(None, {sess.get_inputs()[0].name: x})[0][0]
    sc = o[4:]; best = sc.argmax(0); bs = sc.max(0)
    pips = []
    for i in np.where(bs >= conf)[0]:
        cx, cy, w, h = o[:4, i]
        pips.append((classes[best[i]], float(bs[i]), cx / s, top + cy / s, h / s))
    pips.sort(key=lambda p: -p[1]); keep = []
    for p in pips:
        if all(not (k[0] == p[0] and abs(k[2] - p[2]) < k[4] * 0.5 and abs(k[3] - p[3]) < k[4] * 0.5) for k in keep): keep.append(p)
    # Ecken derselben Karte zusammenfassen (wie PipMerger)
    used = [False] * len(keep); cards = []
    pairs = []
    for i in range(len(keep)):
        for j in range(i + 1, len(keep)):
            a, b = keep[i], keep[j]
            if a[0] != b[0]: continue
            h = max(a[4], b[4]); dx = abs(a[2] - b[2]); dy = abs(a[3] - b[3]); d = (dx * dx + dy * dy) ** 0.5
            if d <= 8 * h and (dy >= 2 * h or dx >= 3.5 * h): pairs.append((d, i, j))
    for d, i, j in sorted(pairs):
        if used[i] or used[j]: continue
        used[i] = used[j] = True; cards.append(keep[i][0])
    cards += [keep[i][0] for i in range(len(keep)) if not used[i]]
    return (inW, inH), len(keep), sorted(cards)
for f in sorted(glob.glob("real/*")):
    img = Image.open(f).convert("RGB")
    for tw in (640, 960):
        size, npips, cards = detect(img, 0.4, tw)
        lines.append(f"{os.path.basename(f)} {img.size} band-in {size} ecken={npips} karten={len(cards)} {cards}")
open("out/pipeline.txt", "w").write("\n".join(lines) + "\n"); print("\n".join(lines))
