"""在项目根目录执行 python record.py --watch i,total -- main.py。只记录当前线程指定源码行执行前的值。"""
import argparse
import base64
import hashlib
import json
from pathlib import Path
import runpy
import sys
import uuid

PLAN = json.loads(base64.b64decode("__PLAN__"))


def main():
    args = argparse.ArgumentParser()
    args.add_argument("--watch", default="")
    args.add_argument("--out", default="lessplain-run.json")
    args.add_argument("entry")
    args.add_argument("arguments", nargs=argparse.REMAINDER)
    options = args.parse_args()
    watch = [name.strip() for name in options.watch.split(",") if name.strip()]
    if len(watch) > 16 or any(not name.isidentifier() or len(name) > 64 for name in watch):
        args.error("最多指定 16 个变量名")
    root = Path.cwd().resolve()
    entry = Path(options.entry).resolve(strict=True)
    if not entry.is_relative_to(root):
        args.error("入口必须在工程内")
    probes = {}
    for item in PLAN["probes"]:
        path = (root / item["path"]).resolve(strict=True)
        if not path.is_relative_to(root):
            args.error("源码路径越界")
        digest = hashlib.sha256(path.read_text(encoding="utf-8").encode()).hexdigest()
        if digest != item["version"]:
            args.error(f"源码版本已变化 {path}")
        probes.setdefault(str(path), {})[item["line"]] = item

    events = []
    run = dict(record=PLAN["record"], revision=PLAN["revision"], events=events,
               runId=str(uuid.uuid4()), entry=entry.relative_to(root).as_posix(), status="complete")
    size = 0

    def observe(frame, event, arg):
        nonlocal size
        targets = probes.get(frame.f_code.co_filename)
        if not targets:
            return None
        if event == "line" and frame.f_lineno in targets:
            if len(events) >= 10000 or size > 7_000_000:
                run["status"] = "truncated"
                return None
            values = {}
            for name in watch:
                if name in frame.f_locals:
                    value = frame.f_locals[name]
                    # 不调用用户对象的 __repr__，也不遍历容器。
                    if type(value) in (str, bool, float, int, type(None)):
                        if type(value) is int and value.bit_length() > 500:
                            continue
                        values[name] = repr(value[:120] if type(value) is str else value)[:160]
            item = dict(seq=len(events) + 1, at=targets[frame.f_lineno], values=values)
            size += len(json.dumps(item, ensure_ascii=False).encode("utf-8")) + 2
            events.append(item)
        return observe

    sys.argv = [str(entry)] + options.arguments
    sys.path.insert(0, str(entry.parent))
    with open(options.out, "x", encoding="utf-8") as output:
        try:
            sys.settrace(observe)
            runpy.run_path(str(entry), run_name="__main__")
        except BaseException:
            run["status"] = "exception"
            raise
        finally:
            sys.settrace(None)
            json.dump(run, output, ensure_ascii=False)
    print(f"{len(events)} 次命中 → {options.out}")


if __name__ == "__main__":
    main()
