"""Prepares the on-device models for the Android app (run by GitHub Actions).
Downloads the same Xenova/clip-vit-base-patch32 ONNX files the Findora desktop app uses, makes int8 versions to keep
the app small, checks the int8 versions still agree with the originals, and writes image.onnx / text.onnx to assets/.
Also writes model_tag.txt: the app uses it to know which image model produced the saved embeddings."""
import argparse
import os
import shutil
import numpy as np
import onnxruntime as ort
from PIL import Image

HF = "Xenova/clip-vit-base-patch32"
HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "..", "app", "src", "main", "assets")
LOGO = os.path.join(HERE, "..", "app", "src", "main", "res", "drawable-nodpi", "logo.png")
MIN_COS = 0.85
MEAN = np.array([0.48145466, 0.4578275, 0.40821073], "f")
STD = np.array([0.26862954, 0.26130258, 0.27577711], "f")


def text_feed():
    rows = [[49406, 320, 1125, 539, 320, 1929, 49407]]
    rng = np.random.default_rng(1)
    for _ in range(4):
        mid = rng.integers(300, 40000, int(rng.integers(4, 12))).tolist()
        rows.append([49406] + mid + list((49407,)))
    ids = np.full((len(rows), 77), 49407, np.int64)
    am = np.zeros_like(ids)
    for i, r in enumerate(rows):
        ids[i, :len(r)] = r
        am[i, :len(r)] = 1
    return {"input_ids": ids, "attention_mask": am}


def image_feed():
    rng = np.random.default_rng(2)
    imgs = []
    if os.path.exists(LOGO):
        imgs.append(Image.open(LOGO).convert("RGB"))
    g = np.linspace(0, 255, 320, dtype="uint8")
    imgs.append(Image.fromarray(np.stack([np.tile(g, (240, 1))] * 3, -1)))
    imgs.append(Image.fromarray((rng.random((60, 80, 3)) * 255).astype("uint8")).resize((640, 480), Image.BICUBIC))
    out = []
    for im in imgs:
        a = np.asarray(im.resize((224, 224), Image.BICUBIC), "f") / 255
        out.append(((a - MEAN) / STD).transpose(2, 0, 1))
    return {"pixel_values": np.stack(out).astype("f")}


def agreement(fp32, other, feed, out):
    sa = ort.InferenceSession(fp32, providers=["CPUExecutionProvider"])
    sb = ort.InferenceSession(other, providers=["CPUExecutionProvider"])
    fa = {k: v for k, v in feed.items() if k in {i.name for i in sa.get_inputs()}}
    fb = {k: v for k, v in feed.items() if k in {i.name for i in sb.get_inputs()}}
    a = sa.run([out], fa)[0]
    b = sb.run([out], fb)[0]
    return float(((a * b).sum(1) / np.linalg.norm(a, axis=1) / np.linalg.norm(b, axis=1)).min())


def get_int8(fp32, remote_q, dst):
    try:
        from huggingface_hub import hf_hub_download
        return hf_hub_download(HF, remote_q)
    except Exception as e:
        print("no prebuilt int8 file:", type(e).__name__)
    try:
        from onnxruntime.quantization import quantize_dynamic, QuantType
        quantize_dynamic(fp32, dst, weight_type=QuantType.QInt8)
        return dst
    except Exception as e:
        print("quantizing failed:", e)
        return None


def prepare(name, fp32, remote_q, feed, out, outdir):
    """Returns True when the small int8 model was used."""
    q = get_int8(fp32, remote_q, os.path.join(outdir, name + "_i8.tmp"))
    use = fp32
    used_int8 = False
    if q:
        c = agreement(fp32, q, feed, out)
        print(f"{name}: int8 vs fp32 worst-case cosine {c:.4f}")
        if c >= MIN_COS:
            use = q
            used_int8 = True
        else:
            print(f"{name}: int8 too lossy, keeping the full-precision model")
    shutil.copyfile(use, os.path.join(outdir, name + ".onnx"))
    print(f"{name}.onnx -> {os.path.getsize(os.path.join(outdir, name + '.onnx')) // 1048576} MB")
    tmp = os.path.join(outdir, name + "_i8.tmp")
    if os.path.exists(tmp):
        os.remove(tmp)
    return used_int8


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--text")
    ap.add_argument("--vision")
    ap.add_argument("--out", default=ASSETS)
    a = ap.parse_args()
    os.makedirs(a.out, exist_ok=True)

    def get(local, remote):
        if local:
            return local
        from huggingface_hub import hf_hub_download
        return hf_hub_download(HF, remote)

    prepare("text", get(a.text, "onnx/text_model.onnx"), "onnx/text_model_quantized.onnx", text_feed(), "text_embeds", a.out)
    img_int8 = prepare("image", get(a.vision, "onnx/vision_model.onnx"), "onnx/vision_model_quantized.onnx", image_feed(), "image_embeds", a.out)
    tag = "xenova-b32-image-" + ("int8" if img_int8 else "fp32")
    with open(os.path.join(a.out, "model_tag.txt"), "w") as f:
        f.write(tag)
    print("model tag:", tag)
    for f in ("vocab.json", "merges.txt"):
        if not os.path.exists(os.path.join(a.out, f)):
            raise SystemExit(f + " is missing from assets/")
