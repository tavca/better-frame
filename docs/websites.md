# Websites

Besides albums, Better Frame can show a website in fullscreen: a calendar, a dashboard, or your own HTML page.
Add one with **Add → Website** on the overview, where it sits in the library next to your albums. Like an album, the
one you opened last comes back with **Resume** and starts when the device turns on. Its page has the button to open it
and all its settings, which are saved as you change them.

The source can be

- a web address (`http://` or `https://`),
- a `data:` URL that holds the whole page, such as `data:text/html,<h1>Hello</h1>` or a `;base64` one, typed or
  pasted into the address field (up to 500,000 characters),
- one HTML file on the device, or
- a folder on the device, with the page to start with (`index.html` if you leave it empty). Use a folder when
  the page has its own stylesheets, scripts or pictures.

The night schedule and the sleep timer apply to websites too.

Some services do not allow signing in inside an app's built-in browser (Google is one). Use their public or
embed link.

## Leaving a website

Each way can be turned off for each website. All lead to the overview.

| Way | Default |
|---|---|
| Button in a corner | on |
| Hold the screen still for 2 seconds | on |
| Hold OK on the remote for 2 seconds | on |
| Back key (goes back in the page first) | on |
| `betterFrame.exit()` | off |

**One way is always on:** if the app or device starts a slideshow or website by itself 4 times within 30
minutes, the fourth time it does not, and shows the overview. So restarting a few times gets you out of anything.
Opening something by hand, or 30 minutes of normal running, resets the count.

## Functions for the page

A page of the website's own address gets `window.betterFrame`, if you turn on at least one function for it.
Other addresses and frames inside the page do not get it. Every function returns a
[Promise](https://developer.mozilla.org/docs/Web/JavaScript/Reference/Global_Objects/Promise), which rejects if
the function is not turned on.

| Toggle | Function | |
|---|---|---|
| Function in the page (under "Ways to leave") | `exit()` | back to the overview |
| Control Better Frame | `playSlideshow(album?)` | start the slideshow, optionally of the album with this name |
| | `openWebsite(name)` | switch to another website |
| | `reload()` | load the page again |
| Screen brightness | `getBrightness()` | 0 to 1 |
| | `setBrightness(value)` | 0 to 1, or `null` for the device's own |
| Screen | `blackScreen(on)` | black until `blackScreen(false)`, a touch or a key |
| | `keepScreenOn(on)` | `false` lets the device's display timeout turn the screen off |
| Volume | `getVolume()`, `setVolume(value)` | media volume, 0 to 1 |
| Device information | `deviceInfo()` | `{ online, charging, battery, model, androidVersion }`; no `battery` without one |
| Screen orientation | `setOrientation(o)` | `"auto"`, `"landscape"` or `"portrait"` |
| List installed apps | `getApps()` | the apps on the device, see below |
| | `getAppIcon(id, size?)` | the app's icon as a PNG data URL, 96 pixels unless you ask for 16 to 512 |
| Open apps | `launchApp(id)` | open the app |

On current Android versions `window.betterFrame` exists before the page's scripts run. On old WebViews it arrives
a little later, with a `betterframeready` event:

```js
function whenReady(run) {
  if (window.betterFrame) run();
  else window.addEventListener('betterframeready', run, { once: true });
}
```

## Apps: a launcher made of a web page

With the two app functions a page can be the device's launcher. Make Better Frame the home screen
(**Settings → Use as home screen**), leave the website open, and Home brings the page back.

`getApps()` gives the device's settings first, then the other apps by name, each like this:

```json
{
  "id": "com.example.player/com.example.player.MainActivity",
  "name": "Player",
  "packageName": "com.example.player",
  "isSettings": false,
  "version": "2.1",
  "versionCode": 21,
  "installedAt": 1767225600000,
  "updatedAt": 1769904000000,
  "system": false,
  "category": "video"
}
```

`category` is there only when the app declares one (Android 8 and later): `game`, `audio`, `video`, `image`,
`social`, `news`, `maps` or `productivity`. `getAppIcon` and `launchApp` take the `id`, or a package name.
Better Frame itself is not in the list.

A small launcher, with both toggles on:

```html
<!DOCTYPE html>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  body { margin: 24px; background: #111; color: #eee; font: 16px sans-serif;
         display: grid; grid-template-columns: repeat(auto-fill, minmax(120px, 1fr)); gap: 16px }
  button { background: none; border: 0; color: inherit; font: inherit; padding: 12px }
  img { display: block; width: 64px; height: 64px; margin: 0 auto 8px }
</style>
<body>
<script>
  async function show() {
    for (const app of await betterFrame.getApps()) {
      const button = document.createElement('button');
      const icon = new Image();
      button.append(icon, app.name);
      button.onclick = () => betterFrame.launchApp(app.id);
      document.body.append(button);
      betterFrame.getAppIcon(app.id).then(url => icon.src = url);
    }
  }
  if (window.betterFrame) show();
  else window.addEventListener('betterframeready', show, { once: true });
</script>
```

For a launcher you probably want to turn the ways to leave that you do not need off, the Back key first.

A fuller version with a clock is in [examples/launcher.html](examples/launcher.html), and
[examples/dashboard.html](examples/dashboard.html) is a dashboard with a clock and a calendar.

A page from a `data:` URL gets the functions and your own script like any other. It runs under a private
address of its own, so it can also keep things in `localStorage`. A `#` in it is part of the page.

## Your own script

For pages you cannot change, turn on **Run your own JavaScript**. It runs after each page of the website's
address has loaded, and can use the functions you turned on.

Dim the screen in the evening (turn on "Screen brightness"):

```js
function dim() {
  const hour = new Date().getHours();
  betterFrame.setBrightness(hour >= 20 || hour < 7 ? 0.1 : null);
}
dim();
setInterval(dim, 60000);
```

## Example page

Put this in a file, add it as a website, and turn on "Device information" and "Function in the page":

```html
<!DOCTYPE html>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<body style="font: 32px sans-serif; text-align: center; background: #111; color: #eee">
<h1 id="time"></h1>
<p id="battery"></p>
<button style="font: inherit" onclick="betterFrame.exit()">Close</button>
<script>
  setInterval(() => time.textContent = new Date().toLocaleTimeString(), 500);
  window.addEventListener('load', async () => {
    if (!window.betterFrame) return;
    const info = await betterFrame.deviceInfo();
    if (info.battery !== undefined) battery.textContent = Math.round(info.battery * 100) + ' % battery';
  });
</script>
```
