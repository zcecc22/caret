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
home-sessions|Servers, with open Sessions
home-servers|Servers, alphabetical
home-empty|First start
home-host-menu|A server’s menu (long-press)
home-session-menu|An open Session’s menu (long-press)
dialog-delete-host|Deleting a server
terminal-session|A live Session
terminal-session-sheet|Sessions, from the first key of the key row
terminal-scrolled-back|Scrolled back
terminal-reconnecting|Reconnecting after a drop, with the old screen still readable
terminal-failed|A connection that failed
host-editor|A new server
host-editor-existing|Editing a server
host-editor-sign-in-menu|Sign-in methods
dialog-discard-changes|Leaving with unsaved changes
keys|Keys
keys-hardware|A Key whose fingerprint the security chip enforces
keys-empty|No Keys yet
keys-add-menu|Adding a Key
dialog-generate-key|Generating a Key
dialog-import-key|Importing a Key
keys-key-menu|A Key’s menu
install-keys|Adding a Key to servers, or removing it
install-keys-paste|Adding, removing or replacing with a pasted authorized_keys file
dialog-replace-keys|Replacing the Keys on servers
session-signatures|What one Session asked your Keys to sign
signature-history|Signature History: what a Key signed, for which Host and command
dialog-rename-key|Renaming a Key
dialog-delete-key|Deleting a Key
dialog-remove-unused|Removing Unused Keys
settings|Settings: one page, the terminal first
settings-font-menu|Font family
settings-known-hosts|Settings: trusted Host Keys
settings-known-hosts-empty|No trusted Host Keys yet
dialog-forget-host-key|Forgetting a Host Key
settings-about|Settings: About and licences
dialog-host-key-new|Trusting a new Host Key
dialog-host-key-changed|A changed Host Key
dialog-keyboard-interactive|Keyboard-interactive login
dialog-security-key-touch|Security Key: touch
dialog-security-key-pin|Security Key: PIN
dialog-stop-forwarding|After refusing a request: stop Agent Forwarding, or keep it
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
