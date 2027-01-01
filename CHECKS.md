# InboxIQ release checks (`com.inboxiq.app`)

Run before every Play release, on one phone: S22 (R5CT61VZ33V, 3-button nav) preferred, else Pixel 9 (41111FDAP0005H, gesture nav). About 10-15 minutes.
Test the `.prtest` build (`com.inboxiq.app.prtest`: release config from the same commit as the AAB, built with `-I ~/Documents/reports/release-checks/prtest.init.gradle`). Never touch the owner's Play install of `com.inboxiq.app`. Google sign-in cannot complete on a sideloaded build: use an email or throwaway test account.
Record the result with `~/.claude/scripts/release-check-record.py` (see `~/Documents/reports/release-checks/README.md`). Use the check ids below (F1..F10, C1.., X1..) as the `name` prefix, e.g. `F2 offline on launch`.
Pass everywhere means: no crash or ANR, every tap visibly does something, no raw `HTTP 4xx` / exception text, nothing tappable under the status or nav bar.

```sh
P=com.inboxiq.app.prtest; S=$(~/.claude/scripts/phone-serial.sh R5CT61VZ33V)   # or 41111FDAP0005H
adb -s $S shell cmd connectivity set-chain3-enabled true                 # block THIS app's network (never airplane mode / Wi-Fi off)
adb -s $S shell cmd connectivity set-package-networking-enabled false $P
adb -s $S shell cmd connectivity set-package-networking-enabled true $P   # unblock, then: set-chain3-enabled false
adb -s $S shell cmd uimode night yes                                     # dark mode; 'night no' to undo
adb -s $S shell cmd locale set-app-locales $P --locales de-DE            # German for this app only; omit --locales to reset
adb -s $S logcat -b crash -d | grep $P                                   # must be empty at the end
```

## 1. Fixed matrix (always run)

| id | Check | How | Pass |
|---|---|---|---|
| F1 | Cold start, fresh install | `adb uninstall $P` (the .prtest copy only), install the .prtest APK from the release commit, launch | first screen within 5 s, onboarding reaches the main screen, no crash |
| F2 | Offline on launch | block network, force-stop, launch | No INTERNET permission: the inbox works the same. Blocking only checks nothing waits on the network; no spinner over 10 s |
| F3 | Offline mid-action | - | skip: Not applicable (SMS uses the cell network, not this block) |
| F4 | Permission refused for good | READ_SMS / RECORD_AUDIO: default-SMS role dialog; thread mic (hold). Deny twice ("Don't allow" both times), or `pm revoke` + `pm set-permission-flags $P <perm> user-fixed` | the tap says access is off and offers a way to Settings (app info); after allowing, the feature works |
| F5 | No app to open a link | disable browsers: `pm disable-user --user 0 com.android.chrome` (+ `com.sec.android.app.sbrowser` on S22); tap A link inside a text message; re-enable with `pm enable` | a message such as "No app on this phone can open this", no crash |
| F6 | Expired / invalid session | - | skip: no sign-in |
| F7 | Nav bar (3-button on S22, gesture on Pixel 9) | on every screen visited in this run, look at the bottom and top edges; screenshot the main screen and one sheet/dialog | no button, field or last list row under or behind the nav or status bar; lists scroll clear of it |
| F8 | Dark mode | `cmd uimode night yes`, relaunch, repeat C1 | all text and icons readable, dialogs and paywall included |
| F9 | German (long text) | `cmd locale set-app-locales $P --locales de-DE`, relaunch, open the C-flow screens | no clipped or overlapping button/tab/dialog text; reset afterwards |
| F10 | Random-tap crash sweep (stands in for the pre-launch report) | `adb -s $S shell monkey -p $P --throttle 300 --pct-syskeys 0 -v 1500` on the .prtest package only (`--pct-syskeys 0` keeps it off system settings). Keep Google Messages as the default SMS app during the sweep so random taps cannot send a text. | the run completes; no `CRASH` / `ANR` in its output and `logcat -b crash` has nothing for $P |

## 2. Core flows

| id | Flow | Steps | Pass |
|---|---|---|---|
| C1 | Default SMS | Fresh install > Choose InboxIQ as default | the role dialog; after accepting, threads load |
| C2 | Send | Open a thread > type > Send (to the owner's own test number only) | the message shows Sent; Undo send works within its window |
| C3 | Not default | Make Google Messages default, send from InboxIQ | "Not sent: InboxIQ can send texts only while it is your default SMS app" + action |
| C4 | Sorting | Inbox sorting tabs | messages are grouped; tapping a tab filters |
| C5 | Block | Long-press a conversation > More > Block number | "Blocked. You can unblock numbers in Settings..." |

## 3. Changed in this release

Filled in by the release agent from the PRs since the last Play release (`git log <last-release-tag-or-sha>..HEAD --merges`). One row per user-visible change; ids X1, X2, ...

| id | PR | Change | Steps | Pass |
|---|---|---|---|---|
| X1 | #92 | Inbox banner buttons wrap in German at large font, clear of the nav bar | de-DE app locale + `settings put system font_scale 1.3`, open the inbox while not default | "Was ändert sich?" and the other button are readable, on two lines if needed, above the nav bar; reset font scale |
| X2 | #92 | Conversation header shows the whole number at large font | open a conversation (or the code conversation) at 1.3x font | the number wraps to its own line, not clipped to "+1" |
| X3 | #92 | Inbox cards no longer push the list off screen | inbox with banner + notifications card | cards take at most ~40% of the height; tabs and list visible; Choose InboxIQ as default button reachable |
| X4 | #92 | Crash-report email that cannot launch no longer crashes | Settings > send crash report / feedback with no mail app (or covered by unit test) | a message shows where to write; no crash |
