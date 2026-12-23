#!/usr/bin/env bash
# Renders the review screenshots and publishes them as the README gallery.
#
# 1. Runs every *Screenshots test with -Pcaret.screenshots (PNGs in app/build/screenshots/).
# 2. Copies them to docs/screenshots/, removing published shots that no longer exist.
# 3. Rewrites the gallery between <!-- gallery:start --> and <!-- gallery:end --> in README.md.
#
# SHOTS below is the gallery's order and captions. A rendered PNG missing from it, or an entry
# with no PNG, fails the script: the gallery never silently drops or invents a screen.
set -euo pipefail
cd "$(dirname "$0")/.."

SHOTS='
home-sessions|Servers, with open sessions
home-servers|Servers in groups
home-search|Search that also connects to user@host
home-collapsed-group|A collapsed group
home-empty|First start
home-sort-menu|Sorting servers
home-host-menu|A server’s menu (long-press)
home-session-menu|An open session’s menu (long-press)
home-group-menu|A group’s menu
dialog-edit-group|Editing a group
dialog-delete-group|Deleting a group
dialog-delete-host|Deleting a server
terminal-session|A live session
terminal-session-sheet|Sessions, from the pill in the key row
terminal-search|Scrollback search
terminal-scrolled-back|Scrolled back
terminal-failed|A connection that failed
terminal-hardware-keyboard|With a hardware keyboard
host-editor|A new server
host-editor-existing|Editing a server
host-editor-sign-in-menu|Sign-in methods
dialog-new-group|A new group, from the editor
dialog-discard-changes|Leaving with unsaved changes
keys|Keys
keys-empty|No keys yet
keys-add-menu|Adding a key
dialog-generate-key|Generating a key
dialog-import-key|Importing a key
keys-key-menu|A key’s menu
dialog-rename-key|Renaming a key
dialog-delete-key|Deleting a key
dialog-remove-unused|Removing unused keys
settings|Settings
settings-terminal|Terminal settings
settings-terminal-lower|Terminal settings: key row and bell
settings-font-menu|Font family
settings-known-hosts|Trusted Host Keys
settings-known-hosts-empty|No trusted Host Keys yet
dialog-forget-host-key|Forgetting a Host Key
settings-licences|Licences
dialog-host-key-new|Trusting a new Host Key
dialog-host-key-changed|A changed Host Key
dialog-quick-connect-password|Quick connect: password
dialog-quick-connect-saved|Quick connect: a saved server matches
dialog-keyboard-interactive|Keyboard-interactive login
dialog-agent-forwarding|Agent Forwarding
dialog-security-key-touch|Security Key: touch
dialog-security-key-pin|Security Key: PIN
dialog-resident-keys|Keys stored on a Security Key
components|Design components
'

rm -rf app/build/screenshots
# --rerun: the PNGs were just deleted, and an up-to-date test task would not write them again.
./gradlew -q testDebugUnitTest -Pcaret.screenshots --tests '*Screenshots*' --rerun

python3 - "$SHOTS" <<'PY'
import os, shutil, sys
shots = [l.split('|', 1) for l in sys.argv[1].strip().splitlines()]
names = [n for n, _ in shots]
built = sorted(f[:-4] for f in os.listdir('app/build/screenshots') if f.endswith('.png'))
unlisted = sorted(set(built) - set(names))
missing = [n for n in names if n not in built]
if unlisted or missing:
    sys.exit(f'gallery out of step: unlisted {unlisted}, missing {missing}')

os.makedirs('docs/screenshots', exist_ok=True)
for f in os.listdir('docs/screenshots'):
    if f.endswith('.png') and f[:-4] not in names:
        os.remove(os.path.join('docs/screenshots', f))
for n in names:
    shutil.copyfile(f'app/build/screenshots/{n}.png', f'docs/screenshots/{n}.png')

rows = []
for i in range(0, len(shots), 3):
    cells = ''.join(
        f'<td align="center" valign="top"><img src="docs/screenshots/{n}.png" width="240" alt="{c}"><br><sub>{c}</sub></td>'
        for n, c in shots[i:i + 3])
    rows.append(f'<tr>{cells}</tr>')
gallery = ('<!-- gallery:start -->\n<details>\n<summary>All screens (' + str(len(shots)) + ')</summary>\n\n'
           '<table>\n' + '\n'.join(rows) + '\n</table>\n</details>\n<!-- gallery:end -->')

readme = open('README.md').read()
start, end = readme.find('<!-- gallery:start -->'), readme.find('<!-- gallery:end -->')
if start < 0 or end < 0:
    sys.exit('README.md has no <!-- gallery:start --> ... <!-- gallery:end --> markers')
readme = readme[:start] + gallery + readme[end + len('<!-- gallery:end -->'):]
open('README.md', 'w').write(readme)
print(f'{len(shots)} screenshots published to docs/screenshots and the README gallery')
PY
