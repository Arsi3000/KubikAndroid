#!/usr/bin/env python3
"""Проверка содержимого живого APK.

Без внешних зависимостей: только стандартная библиотека Python 3.

Запуск:
    python3 tools/check_apk.py <путь к .apk> [--expect version=0.9.13]
                               [--expect versionCode=23] [--json]
    python3 tools/check_apk.py <путь к .apk> --self-test
"""

import argparse
import hashlib
import os
import json
import re
import shutil
import struct
import sys
import tempfile
import zipfile
from pathlib import Path

VERSION_RE = re.compile(r"^\d+\.\d+\.\d+$")
# Более свободная regex для поиска версии внутри бинарного манифеста.
VERSION_SEARCH_RE = re.compile(r"\d+\.\d+\.\d+")


def human_size(n):
    """4 141 775 Б — с пробелами как разрядами."""
    return f"{n:,}".replace(",", " ") + " Б"


def _strings_from_binary_xml(data):
    """Достать кандидаты-строки из бинарного AndroidManifest.xml.

    В AXML строки хранятся в пуле строк в UTF-16LE, перед каждой строкой
    двухбайтовая длина. Простое декодирование всего файла как UTF-16LE тоже
    работает, но может склеить соседние строки, поэтому дополнительно
    разбираем пул строк по длинам.

    Возвращаем список (строки из пула + строки из «плоского» декодирования).
    """
    out = []
    # 1) Плоское декодирование как UTF-16LE — надёжный запасной вариант.
    try:
        flat = data.decode("utf-16le", errors="ignore")
        out.extend(VERSION_SEARCH_RE.findall(flat))
    except Exception:
        pass

    # 2) Разбор пула строк AXML: первые 8 байт — заголовок ResChunk_header
    #    (type=0x0003, headerSize=8), затем stringCount и styleCount.
    try:
        if len(data) >= 28 and struct.unpack_from("<HHI", data, 0)[0] == 0x0003:
            string_count, style_count = struct.unpack_from("<II", data, 8)
            header_size = struct.unpack_from("<I", data, 4)[0]
            offsets_at = 8 + 8  # после stringCount и styleCount
            strings_start = offsets_at + 4 * string_count + 4 * style_count
            if 0 < string_count < 100000 and strings_start < len(data):
                offsets = struct.unpack_from(
                    "<%dI" % string_count, data, offsets_at
                )
                for off in offsets:
                    pos = strings_start + off
                    if pos + 2 > len(data):
                        continue
                    # UTF-16LE: сначала 2 байта длины, но длинные строки
                    # кодируют длину двумя словами (старший бит = 0x8000).
                    first = struct.unpack_from("<H", data, pos)[0]
                    if first & 0x8000:
                        second = struct.unpack_from("<H", data, pos + 2)[0]
                        char_len = ((first & 0x7FFF) << 16) | second
                        pos += 4
                    else:
                        char_len = first
                        pos += 2
                    if char_len > 4096 or pos + 2 * char_len > len(data):
                        continue
                    try:
                        s = data[pos:pos + 2 * char_len].decode(
                            "utf-16le", errors="strict"
                        )
                    except UnicodeDecodeError:
                        continue
                    out.append(s)
    except Exception:
        pass

    return out


def _version_from_manifest(data):
    """Вернуть versionName из бинарного манифеста или None."""
    for s in _strings_from_binary_xml(data):
        if VERSION_RE.match(s):
            return s
    return None


def _find_aapt2():
    """Найти aapt2: сначала в PATH, потом в Android SDK.

    На сервере сборки aapt2 не в PATH, а лежит в build-tools — без этой ветки
    скрипт всегда писал «код неизвестно», хотя версия рядом.
    """
    найден = shutil.which("aapt2")
    if найден:
        return найден
    корни = []
    for имя in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        значение = os.environ.get(имя)
        if значение:
            корни.append(Path(значение))
    корни.append(Path("/opt/android-sdk"))
    for корень in корни:
        папка = корень / "build-tools"
        if not папка.is_dir():
            continue
        # берём самую свежую версию build-tools
        for версия in sorted(папка.iterdir(), reverse=True):
            кандидат = версия / "aapt2"
            if кандидат.is_file() and os.access(кандидат, os.X_OK):
                return str(кандидат)
    return None


def _version_from_aapt2(apk_path):
    """Вызвать aapt2 dump badging; вернуть (versionName, versionCode)."""
    aapt2 = _find_aapt2()
    if not aapt2:
        return None, None
    try:
        import subprocess

        proc = subprocess.run(
            [aapt2, "dump", "badging", str(apk_path)],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=30,
            check=False,
        )
        if proc.returncode != 0:
            return None, None
        text = proc.stdout.decode("utf-8", errors="replace")
        m = re.search(r"versionCode='([^']+)'", text)
        code = m.group(1) if m else None
        m = re.search(r"versionName='([^']+)'", text)
        name = m.group(1) if m else None
        return name, code
    except Exception:
        return None, None


def check_apk(apk_path):
    """Проверить APK и вернуть машинночитаемый отчёт (dict)."""
    apk_path = str(apk_path)
    report = {
        "path": apk_path,
        "size": None,
        "sha256": None,
        "version_name": None,
        "version_code": None,
        "models": [],
        "glb": [],
        "ok": False,
        "problems": [],
    }
    problems = report["problems"]

    p = Path(apk_path)
    if not p.is_file():
        problems.append(f"файл не найден: {apk_path}")
        return report

    try:
        size = p.stat().st_size
        report["size"] = size
    except OSError as e:
        problems.append(f"не удалось получить размер файла: {e}")
        size = None

    # sha256 читаем потоково, чтобы не грузить 4+ МБ в память целиком.
    try:
        h = hashlib.sha256()
        with open(p, "rb") as f:
            for chunk in iter(lambda: f.read(1024 * 1024), b""):
                h.update(chunk)
        report["sha256"] = h.hexdigest()
    except OSError as e:
        problems.append(f"не удалось прочитать файл для sha256: {e}")

    # 1. ZIP и читаемость.
    try:
        with zipfile.ZipFile(p) as z:
            bad = z.testzip()
            if bad is not None:
                problems.append(f"повреждённый entry в zip: {bad}")

            names = z.namelist()

            # 3. Модели.
            for name in names:
                if name.startswith("assets/models/") and name.endswith(".kmesh"):
                    try:
                        model_size = z.getinfo(name).file_size
                    except KeyError:
                        model_size = None
                    report["models"].append({"name": name, "size": model_size})

            # 4. Запрещённые .glb.
            report["glb"] = [n for n in names if n.lower().endswith(".glb")]

            # 2. Версия из манифеста.
            manifest = None
            if "AndroidManifest.xml" in names:
                try:
                    manifest = z.read("AndroidManifest.xml")
                except Exception as e:
                    problems.append(f"не удалось прочитать AndroidManifest.xml: {e}")
            else:
                problems.append("в APK нет AndroidManifest.xml")

            if manifest is not None:
                # Сначала aapt2 (точный вариант), затем запасная ветка.
                vn, vc = _version_from_aapt2(p)
                if vn is not None:
                    report["version_name"] = vn
                    if vc is not None:
                        report["version_code"] = int(vc) if vc.isdigit() else vc
                else:
                    report["version_name"] = _version_from_manifest(manifest)
                    report["version_code"] = None

    except zipfile.BadZipFile:
        problems.append("файл не является корректным zip/apk")
        report["ok"] = False
        return report
    except OSError as e:
        problems.append(f"не удалось открыть APK как zip: {e}")
        report["ok"] = False
        return report

    # Итоговые проверки содержимого.
    if not report["models"]:
        problems.append("нет ни одного assets/models/*.kmesh")

    if report["glb"]:
        problems.append(
            "в APK есть исходники .glb: " + ", ".join(report["glb"])
        )

    report["ok"] = not problems
    return report


def apply_expectations(report, expectations):
    """Сверить --expect k=v. Несовпадение → проблема; неизвестное → заметка.

    Возвращает список проблем. Заметки (невозможность сверить) попадают
    в report['notes'] и не портят вердикт: «неизвестно» — это не «не совпало».
    """
    new_problems = []
    for key, expected in expectations:
        actual = report.get(key)
        if key == "versionCode":
            actual = report.get("version_code")
        elif key == "version":
            actual = report.get("version_name")
        if actual is None:
            report.setdefault("notes", []).append(
                f"--expect {key}={expected}: значение неизвестно, проверка пропущена"
            )
        elif str(actual) != str(expected):
            new_problems.append(
                f"--expect {key}={expected}: получено {actual}"
            )
    return new_problems


def print_human(report, expectations):
    """Короткий человекочитаемый отчёт по-русски."""
    print(f"APK: {Path(report['path']).name}")
    if report["size"] is not None:
        print(f"размер: {human_size(report['size'])}")
    else:
        print("размер: неизвестно")
    print(f"sha256: {report['sha256'] or 'неизвестно'}")
    if report["version_code"] is not None:
        print(
            f"версия: {report['version_name'] or 'неизвестно'} "
            f"(код {report['version_code']})"
        )
    else:
        print(f"версия: {report['version_name'] or 'неизвестно'} (код неизвестно)")
    models = report["models"]
    if models:
        detail = ", ".join(
            f"{Path(m['name']).name} {human_size(m['size']) if m['size'] is not None else 'размер неизвестно'}"
            for m in models
        )
        print(f"модели: {len(models)} ({detail})")
    else:
        print("модели: 0")
    if report["glb"]:
        print("исходники .glb: " + ", ".join(report["glb"]))
    else:
        print("исходники .glb: нет")

    problems = list(report["problems"])
    for note in report.get("notes", []):
        print(f"заметка: {note}")
    if problems:
        print("проблемы:")
        for problem in problems:
            print(f"  - {problem}")
        print("итог: ПРОБЛЕМЫ")
    else:
        print("итог: OK")


def self_test():
    """Собрать два синтетических APK и проверить логику. Возвращает 0/1."""
    import subprocess

    script = Path(__file__).resolve()

    with tempfile.TemporaryDirectory(prefix="check-apk-selftest-") as tmp:
        tmp = Path(tmp)

        good = tmp / "good.apk"
        bad = tmp / "bad.apk"

        manifest = (
            b"\x03\x00\x08\x00"  # RES_XML_TYPE
            + b"\x00" * 24
            + "0.9.13".encode("utf-16le")
        )
        kmesh = b"KMESH" + b"\x00" * 100

        with zipfile.ZipFile(good, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("AndroidManifest.xml", manifest)
            z.writestr("assets/models/a.kmesh", kmesh)

        # Плохой: есть .glb, но нет моделей.
        with zipfile.ZipFile(bad, "w", zipfile.ZIP_DEFLATED) as z:
            z.writestr("AndroidManifest.xml", manifest)
            z.writestr("assets/models/model.glb", b"glTF" + b"\x00" * 100)

        def run(apk, extra=None):
            cmd = [sys.executable, str(script), str(apk)]
            cmd.extend(extra or [])
            proc = subprocess.run(
                cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=False
            )
            return proc.returncode, proc.stdout.decode("utf-8", errors="replace")

        good_rc, good_out = run(good)
        bad_rc, bad_out = run(bad)

        # Проверяем и --json, и --expect.
        good_json_rc, good_json_out = run(
            good, ["--json", "--expect", "version=0.9.13"]
        )
        bad_json_rc, bad_json_out = run(bad, ["--json"])

        failures = []
        if good_rc != 0:
            failures.append(f"правильный APK дал код {good_rc}, ожидался 0")
        if "итог: OK" not in good_out:
            failures.append("правильный APK не дал 'итог: OK'")
        if bad_rc != 1:
            failures.append(f"плохой APK дал код {bad_rc}, ожидался 1")
        if "проблемы:" not in bad_out:
            failures.append("плохой APK не вывел блок 'проблемы:'")
        try:
            gj = json.loads(good_json_out)
            if not gj.get("ok") or gj.get("version_name") != "0.9.13":
                failures.append("--json на правильном APK: ok/version_name неверны")
        except Exception as e:
            failures.append(f"--json на правильном APK не разобрался: {e}")
        try:
            bj = json.loads(bad_json_out)
            if bj.get("ok") or not bj.get("glb") or bj.get("models"):
                failures.append("--json на плохом APK: ok/glb/models неверны")
        except Exception as e:
            failures.append(f"--json на плохом APK не разобрался: {e}")
        if good_json_rc != 0:
            failures.append(f"--expect на правильном APK дал код {good_json_rc}")
        if bad_json_rc != 1:
            failures.append(f"--json на плохом APK дал код {bad_json_rc}, ожидался 1")

        if failures:
            print("самопроверка: ПРОБЛЕМЫ")
            for f in failures:
                print("  - " + f)
            return 1

        print("самопроверка: OK")
        return 0


def parse_expect(values):
    """Разобрать список --expect k=v."""
    result = []
    for raw in values or []:
        if "=" not in raw:
            raise argparse.ArgumentTypeError(
                f"--expect ожидает k=v, получено: {raw!r}"
            )
        key, value = raw.split("=", 1)
        result.append((key.strip(), value.strip()))
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Проверка содержимого живого APK (без внешних зависимостей)."
    )
    parser.add_argument("apk", nargs="?", help="путь к .apk")
    parser.add_argument(
        "--expect",
        action="append",
        metavar="k=v",
        help="ожидаемое значение: version=0.9.13 или versionCode=23 (можно повторять)",
    )
    parser.add_argument("--json", action="store_true", help="машинночитаемый вывод")
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="собрать синтетические APK и проверить саму проверку",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    if not args.apk:
        parser.error("нужен путь к .apk (или --self-test)")

    try:
        expectations = parse_expect(args.expect)
    except argparse.ArgumentTypeError as e:
        parser.error(str(e))
        return 2

    report = check_apk(args.apk)

    # --expect добавляет проблемы, но не отменяет базовый вердикт.
    extra = apply_expectations(report, expectations)
    if extra:
        report["problems"].extend(extra)
        report["ok"] = False

    if args.json:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    else:
        print_human(report, expectations)

    return 0 if report["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
