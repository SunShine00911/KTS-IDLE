#!/usr/bin/env python3
"""Enumerate the feature surface of a Python IDLE installation.

The scope rule (ADR-0044) is: what IDLE does not have, we may skip; what it has, we try to
match; the costly-but-valuable items get deferred on a ledger. That rule only holds if the
inventory is *recomputed*, not remembered — IDLE gains menu items between releases, and a
person diffing two menu lists by eye will miss one.

Reads three sources inside ``idlelib``:

* ``mainmenu.py``   — the menu tree: every user-visible command and its virtual event
* ``config-keys.def`` — the default key sets: every bindable event, including commands that
  are keyboard-only and therefore invisible in the menu tree
* ``*.py``          — the module list: one module per concern, the coarsest reminder of what
  IDLE bothers to implement

Then checks each item against ``docs/idle-parity.md`` by plain substring match and prints what
the ledger does not mention. The match is deliberately dumb: it is a tripwire for "IDLE grew a
menu item and nobody touched the ledger", not a proof of coverage. Anything it flags is read by
a human and either gets a row or gets explained.

Usage::

    python tools/idle_inventory.py                 # find IDLE next to this repo's python
    python tools/idle_inventory.py <idlelib path>  # or point it at one
"""
from __future__ import annotations

import ast
import configparser
import re
import sys
from pathlib import Path

LEDGER = Path(__file__).resolve().parent.parent / 'docs' / 'idle-parity.md'

# Modules that are not feature modules at all: entry points and the package itself.
NOT_FEATURES = {'__init__.py', '__main__.py', 'idle.py', 'idle.pyw'}


def find_idlelib(argv: list[str]) -> Path:
    if len(argv) > 1:
        candidate = Path(argv[1]).expanduser()
    else:
        # The install that ships with this machine's CPython: <prefix>/Lib/idlelib.
        candidate = Path(sys.base_prefix) / 'Lib' / 'idlelib'
    if not (candidate / 'mainmenu.py').is_file():
        sys.exit(f'找不到 idlelib：{candidate}')
    return candidate


def read_menus(idlelib: Path) -> list[tuple[str, str, str]]:
    """Return (menu, label, event) for every menu entry, menus in source order."""
    tree = ast.parse((idlelib / 'mainmenu.py').read_text(encoding='utf-8'))
    for node in tree.body:
        if isinstance(node, ast.Assign) and getattr(node.targets[0], 'id', '') == 'menudefs':
            menus = ast.literal_eval(node.value)
            break
    else:
        sys.exit('mainmenu.py 里没有 menudefs 字面量，解析方式需要跟着改')

    rows = []
    for menu, entries in menus:
        for entry in entries:
            if entry is None:  # a separator
                continue
            label, event = entry
            rows.append((menu, label, event))
    return rows


def read_events(idlelib: Path) -> set[str]:
    """Every event any shipped key set binds — the keyboard-only surface included."""
    text = (idlelib / 'config-keys.def').read_text(encoding='utf-8')
    parser = configparser.ConfigParser(strict=False, interpolation=None)
    parser.read_string(text)
    return {key.strip().strip('<>') for section in parser.sections() for key in parser[section]}


def read_modules(idlelib: Path) -> list[str]:
    return sorted(p.name for p in idlelib.glob('*.py') if p.name not in NOT_FEATURES)


def covers(ledger: str, needle: str) -> bool:
    return needle.lower() in ledger.lower()


def plain_label(label: str) -> str:
    """`_Save Copy As...` is printed as `Save Copy As`; mnemonics, `!` and dots are noise.

    The leading `!` is not decoration: menus.py draws a checkbutton for it.
    """
    text = label.replace('_', '').lstrip('!')  # mnemonics are inline: R_eplace -> Replace
    text = re.sub(r'\.{2,}|…', '', text)
    return re.sub(r'\s+', ' ', text).strip()


def main(argv: list[str]) -> int:
    idlelib = find_idlelib(argv)
    ledger = LEDGER.read_text(encoding='utf-8') if LEDGER.is_file() else ''
    if not ledger:
        sys.exit(f'台账不存在：{LEDGER}')

    menus = read_menus(idlelib)
    events = read_events(idlelib)
    modules = read_modules(idlelib)
    # Menus spell events `<<find>>`; the key file spells them `find`. Normalise before diffing,
    # otherwise every menu command counts as keyboard-only.
    menu_events = {event.strip('<>') for _, _, event in menus}

    print(f'# IDLE 功能清单（{idlelib}）')
    print(f'\n菜单项 {len(menus)}，虚拟事件 {len(events)}（其中键盘专有 {len(events - menu_events)}），'
          f'模块 {len(modules)}。\n')

    print('## 菜单项')
    missing_menu = []
    current = None
    for menu, label, event in menus:
        if menu != current:
            current = menu
            print(f'\n### {menu}')
        ok = covers(ledger, plain_label(label))
        print(f'- {"✓" if ok else "×"} {plain_label(label):<22} {event}')
        if not ok:
            missing_menu.append(f'{menu}/{plain_label(label)}')

    print('\n## 只在键盘上、菜单里没有的事件')
    for event in sorted(events - menu_events):
        print(f'- {"✓" if covers(ledger, event) else "×"} {event}')

    print('\n## 模块')
    missing_module = []
    for module in modules:
        ok = covers(ledger, module)
        print(f'- {"✓" if ok else "×"} {module}')
        if not ok:
            missing_module.append(module)

    print('\n## 结论')
    if not missing_menu and not missing_module:
        print('菜单项与模块全部在台账里出现过。')
    else:
        print('台账里没提到（逐条决定：补一行，或写进「不做」并说明理由）：')
        for item in missing_menu:
            print(f'  - 菜单 {item}')
        for module in missing_module:
            print(f'  - 模块 {module}')
    print('\n注意：「只在键盘上」一节只是列出来，不做覆盖判断——这些事件的名字不会出现在'
          '中文台账里，得对着功能描述看。')
    return 0 if not missing_menu and not missing_module else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv))
