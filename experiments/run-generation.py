#!/usr/bin/env python3
"""Run independent, bounded Codex trials of a Chisel component contract."""

import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = Path("src/main/scala/predictable")
BUILD_FILES = (
    Path("build.sbt"),
    Path("project/build.properties"),
    Path("project/plugins.sbt"),
)
TASKS = {
    "tdma-arbiter": ("TdmaArbiter", "arbiter-trial", "generated"),
    "predictable-fifo": ("PredictableFifo", "fifo-trial", "generated/fifo"),
}


def execute(command, cwd, log, timeout, prompt=None):
    with log.open("w") as stream:
        try:
            return subprocess.run(
                command, cwd=cwd, input=prompt, text=True, stdout=stream,
                stderr=subprocess.STDOUT, timeout=timeout, check=False,
            ).returncode
        except (OSError, subprocess.TimeoutExpired) as error:
            print(error, file=stream)
            return None


def generate(prompt, attempt, model, effort):
    log = attempt / "generation.jsonl"
    response = attempt / "response.txt"
    (attempt / "prompt.txt").write_text(prompt)
    with tempfile.TemporaryDirectory(prefix="generation-context-") as context:
        status = execute([
            "codex", "-a", "never", "exec", "--ephemeral", "--ignore-user-config",
            "--skip-git-repo-check", "--sandbox", "read-only", "--json",
            "-m", model, "-c", f'model_reasoning_effort="{effort}"',
            "-o", str(response), "-",
        ], context, log, 180, prompt)
    if status != 0 or not response.exists():
        return "infrastructure", ""
    for line in log.read_text().splitlines():
        if line.startswith("{"):
            item = json.loads(line).get("item", {})
            if item.get("type") not in {None, "reasoning", "agent_message"}:
                return "protocol-violation", ""
    source = response.read_text().strip()
    fenced = re.fullmatch(r"```(?:scala)?\s*\n(.*?)\n```", source, re.DOTALL)
    return None, fenced.group(1) if fenced else source


def validate(source, attempt, project, module, rtl_directory):
    candidate = attempt / f"{module}.scala"
    candidate.write_text(source + "\n")
    shutil.copyfile(candidate, project / PACKAGE / candidate.name)
    rtl = f"{rtl_directory}/{module}.sv"
    read_rtl = f"read_verilog -sv -DSYNTHESIS {rtl}"
    stages = (
        ("elaboration", ["sbt", f"runMain predictable.Emit{module}"]),
        ("simulation", ["sbt", f"testOnly predictable.{module}Spec"]),
        ("lint", ["verilator", "--lint-only", "-Wno-fatal", rtl]),
        ("generic-synthesis", ["yosys", "-p", f"{read_rtl}; synth -top {module}"]),
        ("ice40-mapping", ["yosys", "-p", f"{read_rtl}; synth_ice40 -top {module}"]),
    )
    for stage, command in stages:
        log = attempt / f"{stage}.log"
        status = execute(command, project, log, 240)
        if status is None:
            return "infrastructure", ""
        if status != 0:
            # Test logs may include checker source or assertions. Reveal only
            # the failed check's descriptive name for simulation repairs.
            lines = log.read_text(errors="replace").splitlines()
            if stage == "simulation":
                lines = [line.lstrip() for line in lines if "*** FAILED ***" in line]
            else:
                lines = [line for line in lines if re.search(r"error|exception|assert", line, re.I)]
            return stage, "\n".join(lines[-15:])
    return "pass", ""


def trial(directory, prompt, args):
    directory.mkdir()
    module, _, rtl_directory = TASKS[args.task]
    record = {
        "task": args.task, "model": args.model, "reasoning_effort": args.effort,
        "started_at": datetime.now(timezone.utc).isoformat(),
        "prompt_sha256": hashlib.sha256(prompt.encode()).hexdigest(),
        "human_interventions": [], "attempts": [],
    }
    with tempfile.TemporaryDirectory(prefix="generation-validation-") as staging:
        project = Path(staging)
        fixtures = BUILD_FILES + (
            PACKAGE / f"Emit{module}.scala",
            Path(f"src/test/scala/predictable/{module}Spec.scala"),
        )
        for fixture in fixtures:
            (project / fixture).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(ROOT / fixture, project / fixture)
        next_prompt = prompt
        for index in range(3):
            attempt = directory / f"attempt-{index}"
            attempt.mkdir()
            problem, source = generate(next_prompt, attempt, args.model, args.effort)
            status, diagnostic = (
                (problem, "") if problem
                else validate(source, attempt, project, module, rtl_directory)
            )
            entry = {"stage": status}
            if problem is None:
                entry["source_sha256"] = hashlib.sha256((source + "\n").encode()).hexdigest()
            record["attempts"].append(entry)
            (directory / "result.json").write_text(json.dumps(record, indent=2) + "\n")
            print(f"{directory.name} attempt {index}: {status}", flush=True)
            if status in {"pass", "infrastructure", "protocol-violation"}:
                break
            next_prompt = (
                f"{prompt}\nA previous source attempt failed at {status}. "
                f"Revise it using this tool feedback only.\n{diagnostic}\n"
                f"Previous source:\n{source}\n"
            )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--task", choices=TASKS, required=True)
    parser.add_argument("--model", required=True)
    parser.add_argument("--effort", choices=["low", "medium", "high"], default="medium")
    parser.add_argument("--runs", type=int, default=3)
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")
    if not re.fullmatch(r"[a-zA-Z0-9._-]+", args.model):
        parser.error("--model must be a model identifier")
    runs = ROOT / "experiments/runs"
    runs.mkdir(exist_ok=True)
    batch = Path(tempfile.mkdtemp(prefix=f"{args.task}-", dir=runs))
    print(batch, flush=True)
    _, prompt_name, _ = TASKS[args.task]
    prompt = (ROOT / f"experiments/prompts/{prompt_name}.md").read_text()
    prompt += "\n" + (ROOT / f"spec/{args.task}.md").read_text()
    for index in range(1, args.runs + 1):
        trial(batch / f"run-{index:02}", prompt, args)
        record = json.loads((batch / f"run-{index:02}/result.json").read_text())
        if record["attempts"][-1]["stage"] == "infrastructure":
            raise SystemExit("Stopped after an infrastructure failure. See the saved logs.")


if __name__ == "__main__":
    main()
