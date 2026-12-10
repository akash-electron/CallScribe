"""Command-line entry point."""

from __future__ import annotations

import argparse
from pathlib import Path
import sys
import tempfile

from .config import Config
from .processing import CallProcessor


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="callscribe", description="Private local call recorder and summarizer")
    parser.add_argument("--config", type=Path, help="config.toml path")
    sub = parser.add_subparsers(dest="command")
    run = sub.add_parser("run", help="start the tray app")
    run.add_argument("--config", dest="subcommand_config", type=Path, help=argparse.SUPPRESS)
    run.add_argument("--no-auto-detect", action="store_true", help="do not enable configured auto-detection")
    app = sub.add_parser("app", help="open the CallScribe desktop window")
    app.add_argument("--config", dest="subcommand_config", type=Path, help=argparse.SUPPRESS)
    app.add_argument("--no-auto-detect", action="store_true", help="do not enable configured auto-detection")
    app.add_argument("--headless", action="store_true", help="run app services without a native window")
    app.add_argument("--check", action="store_true", help="check startup and exit; uses temporary data and available ports unless --config is supplied")
    app.add_argument("--qa-output", type=Path, help="with --check only: exercise the native UI with fixtures and save screenshots (macOS)")
    process = sub.add_parser("process", help="process one audio file")
    process.add_argument("file", type=Path)
    process.add_argument("--app-name")
    process.add_argument("--config", dest="subcommand_config", type=Path, help=argparse.SUPPRESS)
    serve = sub.add_parser("serve", help="start the HTTPS phone API and loopback UI listener")
    serve.add_argument("--config", dest="subcommand_config", type=Path, help=argparse.SUPPRESS)
    serve.set_defaults(command="serve")
    init = sub.add_parser("init", help="create a starter config.toml")
    init.add_argument("--config", dest="subcommand_config", type=Path, help=argparse.SUPPRESS)
    init.set_defaults(command="init")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if not args.command:
        build_parser().print_help()
        return 0
    config_path = getattr(args, "subcommand_config", None) or args.config
    if getattr(args, "qa_output", None) and (not args.check or args.headless or config_path is not None or sys.platform != "darwin"):
        parser.error("--qa-output requires macOS app --check, without --config or --headless; it always uses isolated data.")
    if getattr(args, "check", False) and config_path is None:
        with tempfile.TemporaryDirectory(prefix="callscribe-check-") as scratch:
            config = Config(call_notes_dir=Path(scratch), server_host="127.0.0.1", server_port=0,
                            ui_port=0, audio_retention_days=0, auto_detect=False)
            return _execute(args, config)
    config = Config.load(config_path)
    return _execute(args, config)


def _execute(args: argparse.Namespace, config: Config) -> int:
    config_path = getattr(args, "subcommand_config", None) or args.config
    if args.command == "init":
        print(config.write_example(config_path))
        return 0
    if args.command == "process":
        result = CallProcessor(config).process_file(args.file, app_name=args.app_name)
        print(result.markdown_path)
        if not result.summary_ready:
            print("Summary pending; transcript was saved.", file=sys.stderr)
        return 0
    if args.command == "serve":
        from .server import serve

        serve(config)
        return 0
    if args.command in {"app", "run"}:
        from .app import run_app

        if args.no_auto_detect:
            config.auto_detect = False
        try:
            options = {"qa_output": args.qa_output} if getattr(args, "qa_output", None) else {}
            run_app(config, show=args.command == "app", headless=getattr(args, "headless", False), check=getattr(args, "check", False), **options)
        except KeyboardInterrupt:
            return 0
        except (RuntimeError, OSError) as exc:
            print(f"CallScribe: {exc}", file=sys.stderr)
            return 1
        return 0
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
