# Checks docs/api-mapping.md against both sides it maps:
#   R side    verify/baseline/r-formals.tsv (regenerated live from the
#             installed package and required to be identical)
#   Java side the ApiShape dump (method parameter types by reflection,
#             FilterParams fields, CLI option tables of the running code)
# Every formal of every function must have a row with the installed default;
# the Java parameter types listed must be the method's, in order; every CLI
# option named must exist with the stated default; every option of every
# command must be accounted for (row or "Java-only" line).
# Usage: python3 check_api_mapping.py MAPPING_MD FORMALS_TSV APISHAPE_TXT
#        [--regen]      regenerate FORMALS_TSV from the installed package first
# Prints API_MAPPING_OK ... or every discrepancy, exit 1.
import os
import re
import subprocess
import sys

doc_path, tsv_path, shape_path = sys.argv[1], sys.argv[2], sys.argv[3]
regen = "--regen" in sys.argv[4:]
errors = []


def err(msg):
    errors.append(msg)


# ---------------- R side
if regen:
    env = dict(os.environ)
    env.setdefault("LC_ALL", "C.UTF-8")
    r = subprocess.run(["Rscript", "--vanilla", "verify/r/dump_formals.R", tsv_path + ".live"],
                       capture_output=True, text=True, env=env)
    if r.returncode != 0:
        print("API_MAPPING_ERROR: dump_formals.R failed\n" + r.stderr)
        sys.exit(1)
    live = open(tsv_path + ".live", encoding="utf-8").read()
    os.remove(tsv_path + ".live")
    if live != open(tsv_path, encoding="utf-8").read():
        err("verify/baseline/r-formals.tsv differs from the installed package's signatures "
            "(regenerate it and review the change)")

formals = {}      # function -> list of (arg, default, class)
dots = {}
kind_of = {}
for line in open(tsv_path, encoding="utf-8").read().splitlines():
    f = line.split("\t")
    kind, fn, d, arg, default, cls = f
    kind_of[fn] = kind
    dots[fn] = d == "1"
    if arg == "<none>":
        formals.setdefault(fn, [])
        continue
    formals.setdefault(fn, []).append((arg, default, cls))

# ---------------- Java side
methods = {}      # (class, name) -> [param simple types]
fields = {}       # (class, field) -> simple type
cli = {}          # command -> {option: (kind, state)}
commands = []
for line in open(shape_path, encoding="utf-8").read().splitlines():
    f = line.split("\t")
    if f[0] == "method":
        methods.setdefault((f[1], f[2]), []).append(f[3].split(" ") if f[3] else [])
    elif f[0] == "field":
        fields[(f[1], f[2])] = f[3]
    elif f[0] == "cli":
        cli.setdefault(f[1], {})[f[2]] = (f[3], f[4])
        if f[1] not in commands:
            commands.append(f[1])
    elif f[0] == "MISSING":
        err("Java method not found: " + f[1])
    elif f[0] == "API_SHAPE_DONE":
        pass
    else:
        err("unexpected ApiShape line: " + line)
if not commands:
    print("API_MAPPING_ERROR: no CLI tables in " + shape_path)
    sys.exit(1)

# ---------------- the document
text = open(doc_path, encoding="utf-8").read()
HEADER = re.compile(r"^## (\S+) — (export|helper) — Java `([^`]+)` — CLI `?([\w-]+|none)`?$")
JONLY = re.compile(r"Java-only options of `([\w-]+)`: (.*)\.$")
STATUS = re.compile(r"(not supported|supported|mapped)\b")
sections = {}
order = []
cur = None
in_table = False
java_only = {}
for line in text.splitlines():
    m = HEADER.match(line)
    if m:
        cur = {"name": m.group(1), "kind": m.group(2), "java": m.group(3), "cli": m.group(4), "rows": []}
        sections[cur["name"]] = cur
        order.append(cur["name"])
        in_table = False
        continue
    m = JONLY.search(line)
    if m:
        opts = re.findall(r"`([^`]+)`", m.group(2))
        java_only.setdefault(m.group(1), []).extend(opts)
        cur = None
        in_table = False
        continue
    if line.startswith("| R formal"):
        in_table = cur is not None
        continue
    if in_table and re.match(r"^\|\s*-", line):     # the header separator
        continue
    if in_table and line.startswith("| `"):
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) != 6:
            err("%s: row with %d cells: %s" % (cur["name"], len(cells), line[:60]))
            continue
        cur["rows"].append(cells)
        continue
    if in_table:
        in_table = False


def toks(cell):
    return re.findall(r"`([^`]*)`", cell)


# every function of the package has a section, and only those
for fn in formals:
    if fn not in sections:
        err("no section for " + fn)
for fn in order:
    if fn not in formals:
        err("section for a function the package does not define: " + fn)
if len(order) != len(set(order)):
    err("a section appears twice")

not_supported = []
rows_total = 0
for fn in order:
    s = sections[fn]
    if fn not in formals:
        continue
    if s["kind"] != kind_of[fn]:
        err("%s: documented as %s, installed as %s" % (fn, s["kind"], kind_of[fn]))
    java_ref = s["java"].split(".")
    key = (java_ref[-2], java_ref[-1])
    params = methods.get(key, [None])[0]
    if key not in methods:
        err("%s: Java method %s not found" % (fn, s["java"]))
    doc_params = []
    seen_params = set()
    named_rows = []
    for c_formal, c_default, c_java, c_cli, c_clidef, c_status in s["rows"]:
        rows_total += 1
        t = toks(c_formal)
        formal = t[0] if t else c_formal
        if formal == "...":
            if not dots.get(fn):
                err("%s: row for ... but the function has no ... formal" % fn)
            if c_java != "none" or c_cli != "none":
                err("%s: the ... row must map to none" % fn)
            if not c_status.startswith("not supported"):
                err("%s: ... is not supported by the port" % fn)
            not_supported.append(fn + " ...")
            continue
        named_rows.append(formal)
        inst = [x for x in formals[fn] if x[0] == formal]
        if not inst:
            err("%s: row for a formal the package does not have: %s" % (fn, formal))
            continue
        want = "required" if inst[0][1] == "MISSING" else "`%s`" % inst[0][1]
        if c_default != want:
            err("%s.%s: documented default %s, installed %s" % (fn, formal, c_default, want))
        # status vocabulary
        m = STATUS.match(c_status)
        if not m:
            err("%s.%s: status must start with supported / mapped / not supported: %s" % (fn, formal, c_status))
        elif m.group(1) == "not supported":
            not_supported.append(fn + "." + formal)
            if c_java != "none":
                err("%s.%s: not supported but a Java parameter is named" % (fn, formal))
        elif c_java == "none" and c_cli == "none":
            err("%s.%s: supported but neither a Java parameter nor a CLI option" % (fn, formal))
        # Java parameter: `Type name` is a method parameter (in order);
        # `Type Class.field` a public field of that class;
        # `Class param.field` parameter param of that class and one of its fields
        jt = toks(c_java)
        if c_java != "none" and jt:
            parts = jt[0].split(" ")
            if len(parts) != 2:
                err("%s.%s: Java cell must be `Type name`: %s" % (fn, formal, c_java))
            else:
                jtype, jname = parts
                if "." in jname:
                    holder, fld = jname.split(".", 1)
                    if (holder, fld) in fields:
                        if fields[(holder, fld)] != jtype:
                            err("%s.%s: field %s.%s is %s, documented %s" % (
                                fn, formal, holder, fld, fields[(holder, fld)], jtype))
                    elif (jtype, fld) in fields:
                        if jtype not in seen_params:
                            seen_params.add(jtype)
                            doc_params.append(jtype)
                    else:
                        err("%s.%s: no public field %s" % (fn, formal, jname))
                elif jname in seen_params:
                    err("%s.%s: parameter %s documented twice" % (fn, formal, jname))
                else:
                    seen_params.add(jname)
                    doc_params.append(jtype)
        # CLI option exists with the documented default
        if s["cli"] != "none":
            table = cli.get(s["cli"], {})
            opts = toks(c_cli) if c_cli != "none" else []
            for o in opts:
                if not o.startswith("--"):
                    err("%s.%s: CLI option token is not an option: %s" % (fn, formal, o))
                    continue
                if o not in table:
                    err("%s.%s: command %s has no option %s" % (fn, formal, s["cli"], o))
                    continue
                state = table[o][1]
                if state.startswith("alias:"):          # an alias carries its canonical's value
                    state = table.get(state[6:], ("", "nodefault"))[1]
                if c_clidef == "required":
                    ok = state == "required"
                elif c_clidef == "none":
                    ok = state in ("nodefault", "flag")
                else:
                    ok = c_clidef == "`%s`" % state
                if not ok:
                    err("%s.%s: option %s documented default %s, the command has %s" % (
                        fn, formal, o, c_clidef, state))
    # the documented formals are exactly the installed ones, in order
    if named_rows != [x[0] for x in formals[fn]]:
        err("%s: documented formals %s, installed %s" % (fn, named_rows, [x[0] for x in formals[fn]]))
    if dots.get(fn) and not any(toks(r[0]) == ["..."] for r in s["rows"]):
        err("%s: the ... formal has no row" % fn)
    # the Java parameter types are the method's, in order (functions whose
    # only formal is ... document the closure they return in prose)
    if params is not None and formals[fn] and doc_params != params:
        err("%s: documented Java parameters %s, the method takes %s" % (fn, doc_params, params))
    if s["cli"] != "none" and s["cli"] not in cli:
        err("%s: no command %s" % (fn, s["cli"]))

# every option of every command is accounted for
for cmd in commands:
    used = set(java_only.get(cmd, []))
    for fn in order:
        s = sections[fn]
        if s["cli"] != cmd:
            continue
        for r in s["rows"]:
            used.update(o for o in toks(r[3]) if o.startswith("--"))
    for o in cli[cmd]:
        if o not in used:
            err("option %s of command %s is in no row and no Java-only line" % (o, cmd))
    for o in sorted(used):
        if o not in cli[cmd]:
            err("command %s has no option %s (named by the mapping)" % (cmd, o))
        elif o in java_only.get(cmd, []) and any(
                o in toks(r[3]) for fn in order if sections[fn]["cli"] == cmd for r in sections[fn]["rows"]):
            err("option %s of command %s is both in a row and Java-only" % (o, cmd))

# the commands table (its own section) lists every command with its R function
m = re.search(r"^## Commands.*?\n(.*?)(?=^## )", text, re.M | re.S)
cmd_rows = re.findall(r"^\| `([\w-]+)` \| `(\w+)`", m.group(1), re.M) if m else []
if [c for c, _ in cmd_rows] != commands:
    err("commands table lists %s, the code has %s" % ([c for c, _ in cmd_rows], commands))
for c, fn in cmd_rows:
    if fn not in sections or sections[fn]["cli"] != c:
        err("commands table: %s -> %s does not match the section title" % (c, fn))

if errors:
    print("API_MAPPING_DRIFT: %d discrepancy(ies)" % len(errors))
    for e in errors:
        print("  - " + e)
    sys.exit(1)
n_formals = sum(len(v) for k, v in formals.items())
print("API_MAPPING_OK %d functions (%d exports, %d helpers), %d rows, %d named formals + %d '...', "
      "%d commands, %d options; not supported: %s" % (
          len(order), sum(1 for f in order if kind_of[f] == "export"),
          sum(1 for f in order if kind_of[f] == "helper"), rows_total, n_formals,
          sum(1 for f in order if dots.get(f)), len(commands),
          sum(len(v) for v in cli.values()), ", ".join(not_supported)))
