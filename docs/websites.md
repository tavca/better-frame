# Websites

Besides albums, Better Frame can show a website in fullscreen: a calendar, a dashboard, or your own HTML page.
Add one with **Add → Website** on the overview, where it sits in the library next to your albums. Like an album, the
one you opened last comes back with **Resume** and starts when the device turns on. Its page has the button to open it
and all its settings, which are saved as you change them.

The source can be

- a web address (`http://` or `https://`),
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

On current Android versions `window.betterFrame` exists before the page's scripts run. On old WebViews it arrives
a little later, with a `betterframeready` event:

```js
function whenReady(run) {
  if (window.betterFrame) run();
  else window.addEventListener('betterframeready', run, { once: true });
}
```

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
