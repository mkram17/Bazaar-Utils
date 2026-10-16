"""Render resolved Gradle release details and publishing output in Actions."""

import hashlib
import html
import json
import os
from pathlib import Path
from urllib.parse import quote


def clipped(text, limit):
    data = text.encode("utf-8")
    if len(data) <= limit:
        return text
    return data[:limit].decode("utf-8", errors="ignore") + "\n[Truncated here; full output is in the Publishing details artifact.]"


def cell(value):
    return html.escape(str(value)).replace("|", "&#124;").replace("\n", "<br>")


def details(title, text, limit=50_000):
    return (
        f"<details><summary>{html.escape(title)}</summary>\n\n"
        f"<pre>{clipped(html.escape(text), limit)}</pre>\n\n</details>\n"
    )


def read_json(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        return {"error": str(error)}


def release_link(result):
    if result.get("type") == "github":
        return f"[Release]({result['url']})"
    if result.get("type") == "modrinth":
        return f"[Version](https://modrinth.com/mod/{quote(result['projectId'])}/version/{quote(result['id'])})"
    if result.get("type") == "curseforge":
        slug = result.get("projectSlug")
        if slug:
            return f"[File](https://www.curseforge.com/minecraft/mc-mods/{quote(slug)}/files/{result['fileId']})"
        return f"File ID {result['fileId']} (project {result['projectId']})"
    return "See publisher result below"


def main():
    root = Path.cwd()
    log_dir = Path(os.environ["RUNNER_TEMP"]) / "publish-logs"
    log_dir.mkdir(parents=True, exist_ok=True)
    dry_run = os.environ.get("DRY_RUN", "false").lower() == "true"
    commit = os.environ.get("RELEASE_COMMIT", "unknown")
    server = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
    repo = os.environ.get("GITHUB_REPOSITORY", "mkram17/Bazaar-Utils")
    run_url = f"{server}/{repo}/actions/runs/{os.environ.get('GITHUB_RUN_ID', '')}"

    # Runner masking applies to console output, so also redact the saved log files.
    for log in log_dir.glob("*.log"):
        text = log.read_text(encoding="utf-8", errors="replace")
        for name in ("MODRINTH_TOKEN", "CURSEFORGE_TOKEN", "GITHUB_TOKEN"):
            secret = os.environ.get(name)
            if secret:
                text = text.replace(secret, "***")
        log.write_text(text, encoding="utf-8")

    lines = [
        "# Publishing summary\n",
        f"**Mode:** {'Dry run — no releases uploaded' if dry_run else 'Live publishing'}  ",
        f"**Source:** [modern at {commit[:12]}]({server}/{repo}/commit/{quote(commit)})  ",
        f"**Build:** {os.environ.get('BUILD_OUTCOME', 'unknown')}  ",
        f"**Publishing:** {os.environ.get('PUBLISH_OUTCOME', 'unknown')}\n",
        f"[Workflow logs and downloadable artifacts]({run_url})\n",
    ]
    metadata_files = sorted(root.glob("versions/*/build/publish-metadata.json"))
    if not metadata_files:
        lines.append("Release metadata was not generated. See the build outcome and logs below.\n")

    for metadata_file in metadata_files:
        metadata = read_json(metadata_file)
        if "error" in metadata:
            lines.append(f"Could not read {cell(metadata_file.relative_to(root))}: {cell(metadata['error'])}\n")
            continue
        lines.extend([
            f"## Minecraft {cell(metadata['minecraftVersion'])}\n",
            f"**Title:** {cell(metadata['displayName'])}  ",
            f"**Version:** {cell(metadata['version'])}  ",
            f"**Configured channel:** {cell(metadata['channel'])}  ",
            f"**Java:** {metadata['javaVersion']}\n",
            "### Changelog\n",
            clipped(metadata['changelog'], 30_000) + "\n",
            "### Major update information\n",
            clipped(metadata['majorUpdateNotes'], 10_000) + "\n",
            "### Destinations\n",
            "| Destination | Release type | Status | Result |",
            "| --- | --- | --- | --- |",
        ])
        results = {}
        for destination in metadata['destinations']:
            name = destination['name']
            result_path = metadata_file.parent / "publishMods" / f"publish{name[0].upper()}{name[1:]}.json"
            result = read_json(result_path) if result_path.exists() else None
            results[name] = result
            if result and "error" not in result:
                status = "Preview completed" if dry_run else "Published"
                result_text = "No upload (dry run)" if dry_run else release_link(result)
            else:
                status = "Not completed"
                result_text = "See publishing outcome and logs"
            lines.append(f"| {cell(name)} | {cell(destination['releaseType'])} | {status} | {result_text} |")

        lines.append("\n### Tags and artifacts\n")
        artifacts = set()
        for destination in metadata['destinations']:
            if 'tag' in destination:
                tag = destination['tag']
                label = "Planned tag" if dry_run else "Configured tag"
                lines.append(f"- **{label}:** `{tag}` (target `{destination['commit']}`)")
            artifacts.add(destination['artifact'])
            artifacts.update(destination['additionalFiles'])
        for artifact in sorted(artifacts):
            artifact_path = root / artifact
            if artifact_path.is_file():
                with artifact_path.open("rb") as stream:
                    digest = hashlib.file_digest(stream, "sha256").hexdigest()
                lines.append(f"- `{artifact}` — {artifact_path.stat().st_size:,} bytes; SHA-256 `{digest}`")
            else:
                lines.append(f"- `{artifact}` — not built")
        lines.extend([
            "\n" + details("Resolved publishing settings (including dependencies and supported versions)", json.dumps(metadata['destinations'], indent=2)),
            details("Publisher results" + (" (simulated)" if dry_run else ""), json.dumps(results, indent=2)),
        ])

    for name in ("build", "publish"):
        log = log_dir / f"{name}.log"
        if log.exists():
            lines.append(details(f"Full {name} output", log.read_text(encoding="utf-8"), limit=250_000))
    lines.append("\nDownload **Publishing details** for the complete logs, resolved settings, and publisher result files.\n")
    summary = "\n".join(lines)
    # Leave headroom below GitHub's 1 MiB limit for a step summary.
    if len(summary.encode("utf-8")) > 950_000:
        summary = clipped(summary, 940_000)
    (log_dir / "summary.md").write_text(summary, encoding="utf-8")
    with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as stream:
        stream.write(summary)


if __name__ == "__main__":
    main()
