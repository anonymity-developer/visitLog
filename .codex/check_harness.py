"""Check VisitLog's version-controlled Codex setup with Python 3.11+."""

import json
import re
import tomllib
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
AGENTS = {"backend", "frontend", "photo_pipeline", "qa", "reviewer"}
SKILLS = {"visitlog-feature", "visitlog-verify"}


def require(condition: bool, message: str) -> None:
    if not condition:
        raise SystemExit(message)


def read_toml(path: Path) -> dict:
    with path.open("rb") as source:
        return tomllib.load(source)


def main() -> None:
    config = read_toml(ROOT / ".codex/config.toml")
    marketplace = json.loads((ROOT / ".agents/plugins/marketplace.json").read_text(encoding="utf-8"))
    registered_skills = set()
    for entry in marketplace["plugins"]:
        source_path = entry["source"]["path"]
        plugin_dir = (ROOT / source_path).resolve()
        require(source_path.startswith("./") and plugin_dir.is_relative_to(ROOT), source_path)
        manifest = json.loads((plugin_dir / "plugin.json").read_text(encoding="utf-8"))
        plugin_key = f"{entry['name']}@{marketplace['name']}"
        require(entry["name"] == manifest["name"], f"Manifest name mismatch: {plugin_key}")
        require(config["plugins"].get(plugin_key, {}).get("enabled") is True, f"Disabled: {plugin_key}")
        for path in (plugin_dir / "skills").glob("*/SKILL.md"):
            _, header, body = path.read_text(encoding="utf-8").split("---", maxsplit=2)
            require(f"name: {path.parent.name}" in header.splitlines(), f"Invalid skill name: {path}")
            require("description:" in header and body.strip(), f"Incomplete skill: {path}")
            registered_skills.add(path.parent.name)
    require(registered_skills == SKILLS, f"Unexpected skills: {registered_skills}")

    registered_agents = set()
    for path in (ROOT / ".codex/agents").glob("*.toml"):
        definition = read_toml(path)
        for field in ("name", "description", "developer_instructions"):
            require(isinstance(definition.get(field), str) and bool(definition[field].strip()), f"{path}: {field}")
        require(definition["name"].replace("_", "-") == path.stem, f"Agent name mismatch: {path}")
        registered_agents.add(definition["name"])
    require(registered_agents == AGENTS, f"Unexpected agents: {registered_agents}")
    require(1 <= config["agents"]["max_concurrent_threads_per_session"] <= 3, "Invalid concurrency limit")

    for path in [*ROOT.glob("*.md"), *(ROOT / "docs").glob("*.md")]:
        for target in re.findall(r"\]\(([^)]+)\)", path.read_text(encoding="utf-8")):
            if not target.startswith(("https://", "http://", "#")):
                require((path.parent / target.split("#", 1)[0]).is_file(), f"{path}: broken link {target}")
    print(f"VisitLog harness OK: {len(registered_agents)} agents, {len(registered_skills)} skills")


if __name__ == "__main__":
    main()
