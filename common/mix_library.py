"""Publish successful combination bytes as a reusable, named font library family."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import tempfile
from fontTools.ttLib import TTFont
from font_structure import validate_font

ROLES = {100: "Thin", 200: "ExtraLight", 300: "Light", 400: "Regular", 500: "Medium",
         600: "SemiBold", 700: "Bold", 800: "ExtraBold", 900: "Black"}


def check_cancelled():
    task, marker = os.environ.get("ZIYU_MIX_PARENT_TASK"), os.environ.get("ZIYU_MIX_CANCEL_FILE")
    if task and marker and Path(marker).is_file():
        if f"task={task}" in Path(marker).read_text(encoding="utf-8").splitlines():
            raise ValueError("组合任务已取消")


def persist_task(task_file, result_file):
    check_cancelled()
    task_file = Path(task_file)
    lines = task_file.read_text(encoding="utf-8").splitlines()
    old = dict(line.split("=", 1) for line in lines if "=" in line)
    expected = os.environ.get("ZIYU_MIX_PARENT_TASK")
    if expected and old.get("task") != expected:
        raise ValueError("组合任务已被替换")
    data = json.loads(Path(result_file).read_text(encoding="utf-8"))["data"]
    fields = {"result": "prepared", "generatedFontId": data["id"],
              "generatedFontName": data["name"], "previewSource": data["previewSource"]}
    temp = task_file.with_name(task_file.name + f".prepared.{os.getpid()}")
    try:
        temp.write_text("\n".join([line for line in lines if line.split("=", 1)[0] not in fields]
                                  + [f"{k}={v}" for k, v in fields.items()]) + "\n", encoding="utf-8")
        check_cancelled()
        os.replace(temp, task_file)
    finally:
        temp.unlink(missing_ok=True)
    return fields


def source_label(value):
    return " ".join((value or "").replace("\r", " ").replace("\n", " ").replace("\t", " ").split())[:100]


def publish(source, library, name, request, cjk_name="", latin_name="", digit_name="",
            cjk_id="", latin_id="", digit_id=""):
    check_cancelled()
    name = validate_name(name)

    family = "ZiyuMix" + hashlib.sha256(request.encode()).hexdigest()[:16]
    library = Path(library)
    library.mkdir(parents=True, exist_ok=True)
    manifest = library / f"{family}.conf"
    return _publish(Path(source), library, name, request, family, manifest,
                    cjk_name, latin_name, digit_name, cjk_id, latin_id, digit_id)


def validate_name(name):
    name = name.strip()
    if not name or len(name) > 60 or any(c in name for c in "\r\n\t/\\\0|"):
        raise ValueError("组合名称需为 1–60 个字符，不能包含换行、路径分隔符或竖线")
    return name


def _publish(source, library, name, request, family, manifest,
             cjk_name, latin_name, digit_name, cjk_id, latin_id, digit_id):
    if manifest.is_file():
        saved = dict(line.split("=", 1) for line in manifest.read_text(encoding="utf-8").splitlines() if "=" in line)
        expected = [library / filename for filename in json.loads(saved.get("files", "[]"))]
        if expected and all(p.is_file() for p in expected):
            for key, value in (
                ("cjk_source_name", cjk_name), ("latin_source_name", latin_name),
                ("digit_source_name", digit_name), ("cjk_source_id", cjk_id),
                ("latin_source_id", latin_id), ("digit_source_id", digit_id),
            ):
                if value:
                    saved[key] = source_label(value)
            temp = manifest.with_name(manifest.name + f".tmp.{os.getpid()}")
            try:
                temp.write_text("".join(f"{key}={value}\n" for key, value in saved.items()), encoding="utf-8")
                os.replace(temp, manifest)
            finally:
                temp.unlink(missing_ok=True)
            preview_file = next((p for p in expected if p.name.endswith("-Regular.ttf")), expected[0])
            return {"id": family, "name": saved.get("name", name), "reused": True,
                    "previewSource": str(preview_file), "result": "prepared"}
        raise ValueError("之前保存的组合文件不完整，请先删除该条目再重新生成")
    candidates = ([source] if source.is_file() else sorted(
        p for p in source.iterdir() if p.is_file() and p.suffix.lower() in (".ttf", ".otf", ".font")))
    chosen = {}
    for path in candidates:
        with TTFont(path, lazy=True) as font:
            cmap = validate_font(font, path.stat().st_size, decode_all=False)
            if not all(ord(c) in cmap for c in "中A1"):
                raise ValueError(f"组合产物缺少中文、英文或数字：{path.name}")
            weight = int(font["OS/2"].usWeightClass)
            chosen.setdefault(weight, path)
    if not chosen:
        raise ValueError("没有可保存的完整字体组合")
    stage = Path(tempfile.mkdtemp(prefix=".ziyu-mix-", dir=library))
    published = []
    try:
        names = []
        weight_to_name = {}
        for weight, path in sorted(chosen.items()):
            role = ROLES.get(weight, "Regular") if len(chosen) > 1 else "Regular"
            filename = f"{family}-{role}.ttf"
            shutil.copyfile(path, stage / filename)
            names.append(filename)
            weight_to_name[weight] = filename
        preview_weight = min(weight_to_name.keys(), key=lambda w: (abs(w - 400), w))
        preview_name = weight_to_name[preview_weight]
        (stage / manifest.name).write_text(
            f"name={name}\nsupports_cjk=true\ncombination=true\nrequest={request}\n"
            f"cjk_source_name={source_label(cjk_name)}\nlatin_source_name={source_label(latin_name)}\n"
            f"digit_source_name={source_label(digit_name)}\ncjk_source_id={source_label(cjk_id)}\n"
            f"latin_source_id={source_label(latin_id)}\ndigit_source_id={source_label(digit_id)}\n"
            f"files={json.dumps(names)}\n", encoding="utf-8")
        # Publish the manifest last; failures remove only files created by this call.
        for filename in names:
            check_cancelled()
            target = library / filename
            if target.exists():
                raise ValueError("组合目标文件已存在，未覆盖")
            os.replace(stage / filename, target)
            published.append(target)
        check_cancelled()
        os.replace(stage / manifest.name, manifest)
        return {"id": family, "name": name, "reused": False,
                "previewSource": str(library / preview_name), "result": "prepared"}
    except Exception:
        for target in published:
            target.unlink(missing_ok=True)
        raise
    finally:
        shutil.rmtree(stage)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--validate-name", action="store_true")
    parser.add_argument("--persist-task")
    parser.add_argument("--result-file")
    for argument in ("source", "library", "name", "request", "cjk-name", "latin-name", "digit-name",
                     "cjk-id", "latin-id", "digit-id"):
        parser.add_argument("--" + argument)
    args = parser.parse_args()
    try:
        result = (persist_task(args.persist_task, args.result_file) if args.persist_task else
                  {"name": validate_name(args.name)} if args.validate_name else
                  publish(args.source, args.library, args.name, args.request,
                          getattr(args, "cjk_name"), getattr(args, "latin_name"), getattr(args, "digit_name"),
                          getattr(args, "cjk_id"), getattr(args, "latin_id"), getattr(args, "digit_id")))
        print(json.dumps({"status": "ok", "data": result}, ensure_ascii=False, separators=(",", ":")))
    except Exception as error:
        print(json.dumps({"status": "error", "message": str(error)}, ensure_ascii=False, separators=(",", ":")))
        raise SystemExit(1)
