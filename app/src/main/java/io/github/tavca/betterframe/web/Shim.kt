package io.github.tavca.betterframe.web

/** The JavaScript that gives a page its `window.betterFrame` object. */
object Shim {
    /** Name of the message channel on current WebViews. */
    const val CHANNEL = "__betterFrameNative"

    /** Name of the interface on old WebViews, and of the function that receives its replies. */
    const val LEGACY = "__betterFrameLegacy"
    const val REPLY = "__betterFrameReply"

    private val methods = listOf(
        "exit", "playSlideshow", "openWebsite", "reload", "getBrightness", "setBrightness",
        "keepScreenOn", "blackScreen", "getVolume", "setVolume", "deviceInfo", "setOrientation",
        "getApps", "getAppIcon", "launchApp",
    )

    /** For current WebViews: injected before the page's own scripts, only into the website's origin. */
    fun script(): String = build(
        setup = "if (window !== window.top || !window.$CHANNEL) return; var channel = window.$CHANNEL; channel.onmessage = function (e) { settle(e.data); };",
        send = "channel.postMessage(message);",
    )

    /** For old WebViews: the token keeps frames in the page, which also see the interface, out. */
    fun legacyScript(token: String): String = build(
        setup = "if (!window.$LEGACY) return; var channel = window.$LEGACY; window.$REPLY = settle;",
        send = "channel.post('$token', message);",
    )

    private fun build(setup: String, send: String): String = """
        (function () {
          if (window.betterFrame) return;
          var pending = {}, next = 1;
          function settle(text) {
            var reply = JSON.parse(text), p = pending[reply.id];
            if (!p) return;
            delete pending[reply.id];
            if (reply.ok) p.resolve(reply.result); else p.reject(new Error(reply.error));
          }
          $setup
          function call(method, args) {
            return new Promise(function (resolve, reject) {
              var id = next++;
              pending[id] = { resolve: resolve, reject: reject };
              var message = JSON.stringify({ id: id, method: method, args: args });
              $send
            });
          }
          var api = {};
          [${methods.joinToString { "'$it'" }}].forEach(function (name) {
            api[name] = function () { return call(name, Array.prototype.slice.call(arguments)); };
          });
          window.betterFrame = Object.freeze(api);
          window.dispatchEvent(new Event('betterframeready'));
        })();
    """.trimIndent()

    /** The user's script, run once per loaded page. */
    fun userScript(script: String): String =
        "(function () {\n if (window.__betterFrameScriptRan) return; window.__betterFrameScriptRan = true;\n" +
            " try {\n$script\n } catch (e) { console.error(e); }\n})();"
}
