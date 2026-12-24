# Shield Remote

A small Windows remote for an NVIDIA Shield or another Android TV / Google TV. It sits by the clock, pops up when you need it, and lets your PC keyboard control the TV.

![The remote](docs/remote.png)

## Set it up

1. Download `ShieldRemote.zip` from **Releases** and unzip it somewhere it can stay.
2. Open `ShieldRemote.exe`. Windows may warn that it doesn't know the app, because it isn't signed. Choose **More info**, then **Run anyway**.
3. Pick your TV from the list. The TV has to be on, and on the same network as the PC.
4. Click **Show code on TV** if no code is showing yet, then type the 6 characters from the TV. You only do this once.

It needs Windows 10 or 11 and nothing else installed.

## Make it yours

Click the gear on the remote, or right-click the icon by the clock and choose **Settings**:

- **Name** at the top of the remote
- **Color** of the highlights and the tray icon
- **Shortcut** that opens it from anywhere (Ctrl+Alt+R to start with)
- **App buttons**: add, remove, rename, recolor and reorder. To add an app that isn't listed, open it on the TV first, and **Add…** offers it
- **Start with Windows**

**Switch TV…** in the right-click menu moves to another TV. The remote controls one TV at a time.

## Keys while it is open

| Key | Does |
|---|---|
| Arrows, Enter | Move, OK (hold Enter for a long press) |
| Esc or Backspace | Back |
| Home | Home screen |
| Space | Play / pause |
| Ctrl+Left, Ctrl+Right | Previous, next |
| Page Up, Page Down | Volume |
| Any letter | Starts typing. Enter sends it to the text box open on the TV |

The pin keeps the remote open when you click somewhere else.

## If something doesn't work

- **No TV found:** check that both are on the same network (not a guest Wi-Fi). You can also type the TV's address in Settings; it is in the TV's network settings.
- **"Not paired" after it worked:** right-click the icon and choose **Pair again**.
- **Volume or power does nothing:** that depends on how the TV and sound system are connected.

## What it stores

Settings and the pairing key are in `%APPDATA%\ShieldRemote`, on your PC only. The app talks to your TV and nothing else: no account, no internet, no tracking. Don't share `identity.bin`.

## Build it

Run `build.cmd`. It uses the C# compiler that comes with Windows.

The tests run against a pretend TV and need Python with `androidtvremote2` and `cryptography`:

    bash test/run.sh python some/empty/folder

The protocol is Android TV Remote v2, as documented by [androidtvremote2](https://github.com/tronikos/androidtvremote2).

## License

[MIT](LICENSE)
