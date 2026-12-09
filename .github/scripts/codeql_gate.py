"""Lists every CodeQL finding in the run's log and fails on any high or critical one (security severity 7.0 or more).

The repository is private, where GitHub keeps code-scanning results only on a paid plan, so the SARIF files CodeQL
writes are read here instead. Usage: codeql_gate.py <folder with .sarif files>
"""
import json
import pathlib
import sys

HIGH = 7.0


def severities(run):
    """Rule id -> security severity (0.0 when a rule has none, as quality-only rules do)."""
    out = {}
    tool = run.get("tool", {})
    for component in [tool.get("driver", {})] + tool.get("extensions", []):
        for rule in component.get("rules", []):
            try:
                out[rule["id"]] = float(rule.get("properties", {}).get("security-severity", 0))
            except (TypeError, ValueError):
                out[rule["id"]] = 0.0
    return out


def where(result):
    for loc in result.get("locations", []):
        phys = loc.get("physicalLocation", {})
        uri = phys.get("artifactLocation", {}).get("uri", "?")
        return f"{uri}:{phys.get('region', {}).get('startLine', '?')}"
    return "?"


def main(folder):
    files = sorted(pathlib.Path(folder).glob("*.sarif"))
    if not files:
        print(f"No CodeQL results found in {folder}: the analysis did not finish.")
        return 1
    findings = []
    for f in files:
        for run in json.loads(f.read_text(encoding="utf-8")).get("runs", []):
            sev = severities(run)
            for r in run.get("results", []):
                rule = r.get("ruleId") or r.get("rule", {}).get("id", "?")
                text = r.get("message", {}).get("text", "").splitlines()[0][:200]
                findings.append((sev.get(rule, 0.0), rule, where(r), text))
    findings.sort(reverse=True)
    for s, rule, at, text in findings:
        label = "HIGH" if s >= HIGH else ("security" if s > 0 else "quality")
        print(f"[{label} {s:.1f}] {rule} at {at}: {text}")
    high = [f for f in findings if f[0] >= HIGH]
    print(f"{len(findings)} finding(s), {len(high)} high or critical.")
    return 1 if high else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1] if len(sys.argv) > 1 else "."))
