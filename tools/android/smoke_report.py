#!/usr/bin/env python3
"""Write the Android smoke-test report (report.md) from emulator_smoke.sh output.

Each stage is recorded separately, with where it was observed: in emulation
(this run), or still to be verified on the Xiaomi 14. Nothing is marked as
observed unless this run produced the evidence named next to it.
"""
import argparse
import re
from pathlib import Path

try:
    from PIL import Image
except ImportError:  # the report still lists the files, without image checks
    Image = None

PICKER_RGB = (28, 28, 34)     # DiscPickerActivity background
PROGRAM_RGB = (16, 24, 72)    # smoke program background (homebrew/main.c)
PRESSED_RGB = (80, 240, 120)  # smoke program: box of a pressed pad button
TONE_RGB = (255, 200, 60)     # smoke program: tone indicator while keyed on


def read_steps(path: Path) -> dict:
    steps = {}
    if path.is_file():
        for line in path.read_text(errors="replace").splitlines():
            if "=" in line:
                key, value = line.split("=", 1)
                steps[key.strip()] = value.strip()
    return steps


def share(path: Path, rgb, tolerance=14) -> float:
    """Fraction of pixels within tolerance of rgb, or -1 when unreadable."""
    if Image is None or not path.is_file() or path.stat().st_size == 0:
        return -1.0
    try:
        image = Image.open(path).convert("RGB")
    except OSError:
        return -1.0
    image.thumbnail((360, 360))
    pixels = list(image.get_flattened_data() if hasattr(image, "get_flattened_data")
                  else image.getdata())
    near = sum(1 for p in pixels if all(abs(p[i] - rgb[i]) <= tolerance for i in range(3)))
    return near / max(1, len(pixels))


def differ(a: Path, b: Path) -> bool:
    if Image is None or not a.is_file() or not b.is_file():
        return False
    try:
        ia = Image.open(a).convert("RGB")
        ib = Image.open(b).convert("RGB")
    except OSError:
        return False
    return ia.size == ib.size and ia.tobytes() != ib.tobytes()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--smoke-dir", type=Path, required=True)
    parser.add_argument("--build", choices=("ok", "failed"), required=True)
    parser.add_argument("--apk", default="")
    parser.add_argument("--run-url", default="")
    parser.add_argument("--commit", default="")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--print-thumbnails", action="store_true",
                        help="also print base64 PNG thumbnails of the screenshots")
    args = parser.parse_args()

    d = args.smoke_dir
    steps = read_steps(d / "steps.txt")
    device = (d / "device.txt").read_text(errors="replace") if (d / "device.txt").is_file() else ""
    logcat = (d / "logcat.txt").read_text(errors="replace") if (d / "logcat.txt").is_file() else ""
    log_lines = logcat.splitlines()
    runtime_lines = [l for l in log_lines if re.search(r"\b[VDIWEF]/psxrecomp\s*\(", l)]
    sdl_lines = [l for l in log_lines if re.search(r"\b[VDIWEF]/SDL[A-Za-z/]*\s*\(", l)]
    crash_lines = [l for l in log_lines
                   if re.search(r"FATAL EXCEPTION|Fatal signal|UnsatisfiedLinkError|SIGSEGV|SIGABRT", l)]
    refused = [l for l in runtime_lines if "start refused" in l or "verification failed" in l]
    audio_lines = [l for l in runtime_lines if re.search(r"audio", l, re.I)]

    picker = share(d / "picker.png", PICKER_RGB)
    program1 = share(d / "game-1.png", PROGRAM_RGB)
    program2 = share(d / "game-2.png", PROGRAM_RGB)
    moving = differ(d / "game-1.png", d / "game-2.png")
    picked_program = share(d / "picker-game.png", PROGRAM_RGB)
    pressed = share(d / "game-input.png", PRESSED_RGB, tolerance=20)
    tone = share(d / "game-input.png", TONE_RGB, tolerance=8)
    touched = share(d / "game-touch.png", PRESSED_RGB, tolerance=20)

    def fmt(x):
        return "n/d" if x < 0 else f"{x:.1%}"

    ran = bool(steps)
    rows = []
    rows.append(("Compilazione (NDK 28.2.13676358, API 35, arm64-v8a)",
                 "riuscita" if args.build == "ok" else "fallita", "CI (GitHub Actions)",
                 f"APK `{args.apk}`" if args.apk else "vedi log della run"))
    rows.append(("Installazione",
                 {"ok": "riuscita", "failed": "fallita"}.get(steps.get("install"), "non eseguita"),
                 "emulazione" if ran else "da verificare su Xiaomi 14",
                 "`install.txt`"))
    rows.append(("Avvio dell'app",
                 {"ok": "riuscito", "failed": "fallito"}.get(steps.get("launch"), "non eseguito"),
                 "emulazione" if ran else "da verificare su Xiaomi 14",
                 "processo attivo dopo 10 s"))
    picker_ok = picker >= 0.30
    rows.append(("Schermata iniziale (scelta del disco)",
                 "visibile" if picker_ok else ("non riconosciuta" if picker >= 0 else "non eseguita"),
                 "emulazione" if picker >= 0 else "da verificare su Xiaomi 14",
                 f"`picker.png`, sfondo del selettore sul {fmt(picker)} dei pixel"))
    program_ok = program1 >= 0.20 and program2 >= 0.20 and moving and not refused and not crash_lines
    rows.append(("Esecuzione del programma di prova (OpenBIOS + homebrew)",
                 "in esecuzione" if program_ok else ("non riconosciuta" if ran else "non eseguita"),
                 "emulazione" if ran else "da verificare su Xiaomi 14",
                 f"`game-1.png`/`game-2.png`: sfondo del programma {fmt(program1)} e {fmt(program2)}, "
                 f"immagini {'diverse (contatore in avanzamento)' if moving else 'uguali'}"))
    picker_flow = steps.get("picker_select") == "ok" and picked_program >= 0.20
    rows.append(("Selezione del disco con il file picker (CHD)",
                 "riuscita, il programma parte" if picker_flow else
                 ("non riuscita" if "picker_select" in steps else "non eseguita"),
                 "emulazione" if "picker_select" in steps else "da verificare su Xiaomi 14",
                 f"DocumentsUI guidato con uiautomator (`docs-1.png`); `picker-game.png`: "
                 f"sfondo del programma {fmt(picked_program)}. Il percorso CUE/BIN passa da run-as"))
    rows.append(("Input da tastiera (X tenuto premuto = Croce)",
                 "ricevuto dal programma" if pressed > 0.001 else
                 ("non visibile" if pressed >= 0 else "non eseguito"),
                 "emulazione" if pressed >= 0 else "da verificare",
                 f"`game-input.png`: riquadro del tasto premuto sul {fmt(pressed)} dei pixel"))
    rows.append(("Tasti a schermo (Croce tenuta premuta)",
                 "ricevuto dal programma" if touched > 0.001 else
                 ("non visibile" if touched >= 0 else "non eseguito"),
                 "emulazione" if touched >= 0 else "da verificare",
                 f"`game-touch.png`: riquadro del tasto premuto sul {fmt(touched)} dei pixel"))
    rows.append(("Gamepad Bluetooth", "da verificare", "da verificare su Xiaomi 14",
                 "l'emulatore non ha un gamepad Bluetooth"))
    rows.append(("Audio",
                 "tono avviato dal programma, uscita non ascoltata" if tone > 0.0005 else "da verificare",
                 "da verificare su Xiaomi 14",
                 f"indicatore del tono in `game-input.png` sul {fmt(tone)} dei pixel; "
                 f"l'emulatore gira senza audio; righe audio nel log: {len(audio_lines)}"))

    lines = ["# PSXRecomp Android: report del test", ""]
    if args.commit:
        lines.append(f"Commit: `{args.commit}`  ")
    if args.run_url:
        lines.append(f"Run: {args.run_url}  ")
    if device:
        lines.append("Dispositivo di test: " + ", ".join(device.strip().splitlines()))
    lines += ["", "| Fase | Esito | Dove | Evidenza |", "|---|---|---|---|"]
    lines += [f"| {a} | {b} | {c} | {e} |" for a, b, c, e in rows]
    lines += ["", "Nessuna fase è stata osservata sullo Xiaomi 14 in questa run.", ""]
    if crash_lines:
        lines += ["## Errori nel log", "", "```", *crash_lines[:20], "```", ""]
    if refused:
        lines += ["## Avvio rifiutato dal runtime", "", "```", *refused[:10], "```", ""]
    lines += ["## Righe del runtime (logcat, tag psxrecomp)", "", "```",
              *(runtime_lines[:120] or ["(nessuna)"]), "```", ""]
    lines += ["## Righe di SDL (logcat)", "", "```",
              *(sdl_lines[:40] or ["(nessuna)"]), "```", ""]
    args.out.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(args.out.read_text(encoding="utf-8"))
    if args.print_thumbnails and Image is not None:
        # Small copies of the screenshots in the job log, readable where the
        # artifact storage is not.
        import base64
        import io
        for name in ("picker.png", "docs-1.png", "picker-game.png", "game-1.png",
                     "game-2.png", "game-input.png", "game-touch.png"):
            path = d / name
            if not path.is_file() or path.stat().st_size == 0:
                continue
            try:
                image = Image.open(path).convert("RGB")
            except OSError:
                continue
            image.thumbnail((480, 480))
            buffer = io.BytesIO()
            image.save(buffer, format="PNG", optimize=True)
            print(f"THUMBNAIL-BEGIN {name}")
            print(base64.b64encode(buffer.getvalue()).decode("ascii"))
            print(f"THUMBNAIL-END {name}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
