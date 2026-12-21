"""Check VisitLog's version-controlled Claude Code setup with Python 3.11+."""

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
AGENTS = {"backend", "frontend", "photo-pipeline", "qa", "reviewer"}
SKILLS = {"visitlog-feature", "visitlog-verify"}
READ_ONLY = {"qa", "reviewer"}


def require(condition: bool, message: str) -> None:
    if not condition:
        raise SystemExit(message)


def front_matter(path: Path) -> dict:
    parts = path.read_text(encoding="utf-8").split("---", maxsplit=2)
    require(len(parts) == 3 and parts[2].strip(), f"Incomplete front matter or body: {path}")
    fields = dict(
        line.split(":", 1) for line in parts[1].strip().splitlines() if ":" in line
    )
    return {key.strip(): value.strip() for key, value in fields.items()}


def main() -> None:
    claude_md = (ROOT / "CLAUDE.md").read_text(encoding="utf-8")
    require("@AGENTS.md" in claude_md, "CLAUDE.md must import @AGENTS.md")
    for target in re.findall(r"`(docs/[\w.-]+\.md)`", claude_md):
        require((ROOT / target).is_file(), f"CLAUDE.md references missing {target}")

    settings = json.loads((ROOT / ".claude/settings.json").read_text(encoding="utf-8"))
    deny = settings["permissions"]["deny"]
    require(any(rule.startswith("Read(./.env") for rule in deny), "settings must deny reading .env")
    require("Bash(git push --force:*)" in deny, "settings must deny force push")

    found = set()
    for path in (ROOT / ".claude/agents").glob("*.md"):
        meta = front_matter(path)
        require(meta.get("name") == path.stem, f"Agent name mismatch: {path}")
        require(bool(meta.get("description")) and bool(meta.get("tools")), f"Incomplete agent: {path}")
        tools = {tool.strip() for tool in meta["tools"].split(",")}
        if path.stem in READ_ONLY:
            require(not tools & {"Edit", "Write"}, f"{path.stem} must stay read-only")
        found.add(path.stem)
    require(found == AGENTS, f"Unexpected agents: {found}")

    skills = set()
    for path in (ROOT / ".claude/skills").glob("*/SKILL.md"):
        meta = front_matter(path)
        require(meta.get("name") == path.parent.name, f"Skill name mismatch: {path}")
        require(bool(meta.get("description")), f"Skill without description: {path}")
        skills.add(path.parent.name)
    require(skills == SKILLS, f"Unexpected skills: {skills}")
    print(f"VisitLog Claude setup OK: {len(found)} agents, {len(skills)} skills")


if __name__ == "__main__":
    main()
