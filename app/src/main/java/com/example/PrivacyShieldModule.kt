package com.example

import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * PrivacyShieldModule: blocks known third-party tracking scripts, fingerprinting SDKs,
 * telemetry/ad domains, and browser fingerprinting APIs (Canvas, WebGL, AudioContext,
 * hardware/battery enumeration) without breaking first-party site functionality.
 */
object PrivacyShieldModule {

    enum class BlockCategory {
        NONE,
        USER_ALLOWED,
        USER_BLOCKED,
        TRACKER_DOMAIN,
        THIRD_PARTY_TRACKING_SCRIPT,
        FINGERPRINTING_SCRIPT
    }

    data class RequestEvaluation(
        val shouldBlock: Boolean,
        val category: BlockCategory,
        val matchedRule: String = "",
        val isScriptMime: Boolean = false
    )

    data class BlockedEvent(
        val host: String,
        val detail: String,
        val category: String
    )

    data class ShieldStats(
        val trackerCount: Int,
        val fingerprintCount: Int,
        val trackerByCategory: Map<String, Int>,
        val fingerprintBySurface: Map<String, Int>,
        val recentEvents: List<BlockedEvent>
    )

    private const val MAX_RECENT_EVENTS = 40

    private val random = SecureRandom()

    @Volatile
    var sessionSalt: Int = nextNonZeroSalt()
        private set

    private val trackerBlockCount = AtomicInteger(0)
    private val fingerprintBlockCount = AtomicInteger(0)
    private val trackerCategoryCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val fingerprintSurfaceCounts = ConcurrentHashMap<String, AtomicInteger>()
    private val recentEventsLock = Any()
    private val recentEvents = ArrayDeque<BlockedEvent>(MAX_RECENT_EVENTS)

    private fun nextNonZeroSalt(): Int {
        val v = random.nextInt()
        return if (v == 0) 0x5A17C0DE else v
    }

    fun rotateSession() {
        sessionSalt = nextNonZeroSalt()
        resetSessionStats()
    }

    fun resetSessionStats() {
        trackerBlockCount.set(0)
        fingerprintBlockCount.set(0)
        trackerCategoryCounts.clear()
        fingerprintSurfaceCounts.clear()
        synchronized(recentEventsLock) {
            recentEvents.clear()
        }
    }

    fun recordBlockedRequest(host: String, evaluation: RequestEvaluation) {
        if (!evaluation.shouldBlock) return
        trackerBlockCount.incrementAndGet()
        val catName = evaluation.category.name
        trackerCategoryCounts.computeIfAbsent(catName) { AtomicInteger(0) }.incrementAndGet()
        appendRecentEvent(
            BlockedEvent(
                host = host.ifBlank { "unknown" },
                detail = evaluation.matchedRule.ifBlank { catName },
                category = catName
            )
        )
    }

    fun recordFingerprintAttempt(surface: String?, host: String?) {
        val cleanSurface = surface?.trim()?.lowercase()?.take(32).orEmpty().ifBlank { "unknown" }
        val cleanHost = host?.trim()?.lowercase()?.take(128).orEmpty().ifBlank { "page" }
        fingerprintBlockCount.incrementAndGet()
        fingerprintSurfaceCounts.computeIfAbsent(cleanSurface) { AtomicInteger(0) }.incrementAndGet()
        appendRecentEvent(
            BlockedEvent(
                host = cleanHost,
                detail = cleanSurface,
                category = "FINGERPRINT_API"
            )
        )
    }

    private fun appendRecentEvent(event: BlockedEvent) {
        synchronized(recentEventsLock) {
            if (recentEvents.size >= MAX_RECENT_EVENTS) {
                recentEvents.removeFirst()
            }
            recentEvents.addLast(event)
        }
    }

    fun getStats(): ShieldStats {
        val eventsCopy = synchronized(recentEventsLock) { recentEvents.toList().asReversed() }
        return ShieldStats(
            trackerCount = trackerBlockCount.get(),
            fingerprintCount = fingerprintBlockCount.get(),
            trackerByCategory = trackerCategoryCounts.entries.associate { it.key to it.value.get() },
            fingerprintBySurface = fingerprintSurfaceCounts.entries.associate { it.key to it.value.get() },
            recentEvents = eventsCopy
        )
    }

    // Known fingerprinting SDK & device-profiling domains
    val fingerprintingDomains: Set<String> = hashSetOf(
        "fingerprintjs.com",
        "fpjs.io",
        "openfpcdn.io",
        "fpnpmcdn.net",
        "fptls.com",
        "iovation.com",
        "online-metrix.net",
        "deviceprint.com",
        "maxmind.com",
        "seon.io"
    )

    // Known ad, tracker, telemetry, session-replay, and audio-beacon domains
    val knownTrackerDomains: Set<String> = hashSetOf(
        "doubleclick.net", "googlesyndication.com", "google-analytics.com",
        "googletagmanager.com", "adservice.google.com", "facebook.net",
        "connect.facebook.net", "pixel.facebook.com", "scorecardresearch.com",
        "criteo.com", "criteo.net", "taboola.com", "outbrain.com", "amazon-adsystem.com",
        // Major ad exchanges / DSPs / verification / analytics
        "adnxs.com", "adform.net", "adsrvr.org", "pubmatic.com",
        "rubiconproject.com", "openx.net", "smartadserver.com",
        "moatads.com", "adsafeprotected.com", "quantserve.com",
        "hotjar.com", "clarity.ms", "chartbeat.com", "chartbeat.net",
        "mixpanel.com", "amplitude.com", "heapanalytics.com",
        "logrocket.com", "smartlook.com", "inspectlet.com",
        "quantummetric.com", "contentsquare.net", "pendo.io",
        // Audio beacon services
        "silverpush.co", "silverpush.com", "sonicnotify.com", "lisnr.com",
        "signal360.com", "shopkick.com",
        // Ad networks, exchanges, and cross-site trackers
        "googleadservices.com", "googletagservices.com", "2mdn.net", "serving-sys.com",
        "advertising.com", "adtechus.com", "adcolony.com", "applovin.com",
        "mopub.com", "inmobi.com", "chartboost.com", "vungle.com",
        "tapjoy.com", "smaato.net", "bidswitch.net", "casalemedia.com",
        "contextweb.com", "33across.com", "sharethrough.com", "triplelift.com",
        "indexww.com", "lijit.com", "sovrn.com", "yieldmo.com",
        "gumgum.com", "teads.tv", "media.net", "ads-twitter.com",
        "analytics.twitter.com", "ads.twitter.com", "analytics.tiktok.com", "ads.tiktok.com",
        "bat.bing.com", "ads.linkedin.com", "px.ads.linkedin.com", "snap.licdn.com",
        "ads.pinterest.com", "ct.pinterest.com", "tr.snapchat.com", "sc-static.net",
        "alb.reddit.com", "pixel-config.reddit.com",
        "bluekai.com", "demdex.net", "omtrdc.net", "2o7.net", "everesttech.net",
        "krxd.net", "rlcdn.com", "agkn.com", "mathtag.com",
        "tapad.com", "exelator.com", "eyeota.net", "crwdcntrl.net",
        "rfihub.com", "revcontent.com", "mgid.com", "zemanta.com",
        "popads.net", "popcash.net", "propellerads.com", "exoclick.com",
        "juicyads.com", "trafficjunky.net", "adsterra.com",
        "segment.io", "segment.com", "cdn.segment.com",
        "fullstory.com", "mouseflow.com", "crazyegg.com", "luckyorange.com",
        "app-measurement.com", "appsflyer.com", "kochava.com",
        "branch.io", "adjust.com", "singular.net", "tenjin.com",
        "mc.yandex.ru", "matomo.org", "plausible.io",
        "hs-analytics.net", "hs-scripts.com", "hsadspixel.net",
        "mktoresp.com", "munchkin.marketo.net", "pi.pardot.com",
        "browser.sentry-cdn.com", "bugsnag.com", "nr-data.net", "bam.nr-data.net",
        "datadoghq-browser-agent.com", "browser-intake-datadoghq.com",
        "onesignal.com", "pushengage.com"
    )

    private val twoPartPublicSuffixes = hashSetOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk",
        "com.au", "net.au", "org.au", "edu.au",
        "co.jp", "ne.jp", "or.jp", "ac.jp",
        "co.in", "net.in", "org.in", "firm.in", "gen.in",
        "com.br", "net.br", "org.br",
        "co.nz", "co.za", "com.mx", "com.sg", "com.hk", "com.tw", "co.kr"
    )

    private val fingerprintScriptPathMarkers = listOf(
        "fingerprintjs",
        "fingerprint2",
        "fp.min.js",
        "fp.js",
        "fpjs",
        "openfp",
        "clientjs",
        "creepjs",
        "thumbmark",
        "device-fingerprint",
        "browser-fingerprint",
        "/fp/v"
    )

    private val trackingScriptPathMarkers = listOf(
        "/gtag/js",
        "/gtm.js",
        "/fbevents.js",
        "/analytics.js",
        "/ga.js",
        "/uwt.js",
        "/bat.js",
        "/snaptr.js",
        "/insight.min.js",
        "/munchkin.js",
        "/matomo.js",
        "/piwik.js",
        "/plausible.js",
        "/tracker.js",
        "/tracking.js",
        "/telemetry.js",
        "/beacon.js",
        "/pixel.js",
        "/pixels.js",
        "/g/collect",
        "/j/collect",
        "/ads/ga-audiences",
        "/pagead/"
    )

    private val trackingPixelEndpoints = listOf(
        "/collect",
        "/beacon",
        "/telemetry",
        "/tr"
    )

    private val trackingQueryKeys = listOf(
        "tid=", "ev=", "cid=", "fbp=", "fbc=", "gclid=", "fbclid=", "pixel_id=", "event="
    )

    fun extractHost(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            val parsed = URI(url.trim())
            parsed.host?.lowercase()?.trimEnd('.').orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun registrableDomain(host: String): String {
        val clean = host.lowercase().trim().trimEnd('.')
        if (clean.isEmpty()) return ""
        val parts = clean.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return clean
        val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
        return if (twoPartPublicSuffixes.contains(lastTwo) && parts.size >= 3) {
            "${parts[parts.size - 3]}.$lastTwo"
        } else {
            lastTwo
        }
    }

    fun isThirdPartyRequest(requestHost: String, pageHost: String?): Boolean {
        val reqClean = requestHost.lowercase().trim().trimEnd('.')
        val pageClean = pageHost?.lowercase()?.trim()?.trimEnd('.').orEmpty()
        if (reqClean.isEmpty() || pageClean.isEmpty()) return false
        return registrableDomain(reqClean) != registrableDomain(pageClean)
    }

    fun isHostAllowed(host: String?, userAllowHosts: Set<String>): Boolean {
        val h = host?.lowercase()?.trim()?.trimEnd('.').orEmpty()
        if (h.isEmpty()) return false
        return userAllowHosts.any { allowed ->
            val a = allowed.trim().lowercase()
            a.isNotEmpty() && h.contains(a)
        }
    }

    private fun matchDomainSet(host: String, domainSet: Set<String>): String? {
        var d = host.lowercase().trim().trimEnd('.')
        while (d.isNotEmpty()) {
            if (domainSet.contains(d)) return d
            val dot = d.indexOf('.')
            if (dot < 0) break
            d = d.substring(dot + 1)
        }
        return null
    }

    private fun looksLikeScriptUrl(lowerPath: String): Boolean {
        return lowerPath.endsWith(".js") ||
            lowerPath.endsWith(".mjs") ||
            lowerPath.contains("/gtag/js") ||
            lowerPath.contains("/gtm.js") ||
            lowerPath.contains("/fbevents.js") ||
            lowerPath.contains("/analytics.js") ||
            lowerPath.contains("/ga.js")
    }

    fun evaluateRequest(
        requestUrl: String,
        requestHost: String,
        pageUrl: String?,
        isMainFrame: Boolean,
        blockerEnabled: Boolean,
        userBlockHosts: Set<String>,
        userAllowHosts: Set<String>,
        refererUrl: String? = null
    ): RequestEvaluation {
        if (!blockerEnabled) {
            return RequestEvaluation(shouldBlock = false, category = BlockCategory.NONE)
        }

        val lowerUrl = requestUrl.lowercase()
        if (!lowerUrl.startsWith("http://") && !lowerUrl.startsWith("https://")) {
            return RequestEvaluation(shouldBlock = false, category = BlockCategory.NONE)
        }

        val cleanReqHost = requestHost.ifBlank { extractHost(requestUrl) }.lowercase().trimEnd('.')
        if (cleanReqHost.isEmpty()) {
            return RequestEvaluation(shouldBlock = false, category = BlockCategory.NONE)
        }

        val pageHost = extractHost(pageUrl).ifBlank { extractHost(refererUrl) }
        if (isHostAllowed(cleanReqHost, userAllowHosts) || isHostAllowed(pageHost, userAllowHosts)) {
            return RequestEvaluation(shouldBlock = false, category = BlockCategory.USER_ALLOWED)
        }

        val (lowerPath, lowerQuery) = try {
            val uri = URI(requestUrl)
            (uri.path?.lowercase().orEmpty()) to (uri.rawQuery?.lowercase().orEmpty())
        } catch (_: Exception) {
            val noScheme = lowerUrl.substringAfter("://").substringAfter('/', "")
            val pathPart = "/" + noScheme.substringBefore('?').substringBefore('#')
            val queryPart = noScheme.substringAfter('?', "").substringBefore('#')
            pathPart to queryPart
        }

        val isScript = looksLikeScriptUrl(lowerPath)

        // User-defined custom block rules apply to matching hosts
        val userRule = userBlockHosts.firstOrNull { rule ->
            val r = rule.trim().lowercase()
            r.isNotEmpty() && cleanReqHost.contains(r)
        }
        if (userRule != null) {
            return RequestEvaluation(
                shouldBlock = true,
                category = BlockCategory.USER_BLOCKED,
                matchedRule = userRule,
                isScriptMime = isScript
            )
        }

        // Known fingerprinting SDK domains
        matchDomainSet(cleanReqHost, fingerprintingDomains)?.let { matched ->
            return RequestEvaluation(
                shouldBlock = true,
                category = BlockCategory.FINGERPRINTING_SCRIPT,
                matchedRule = matched,
                isScriptMime = isScript
            )
        }

        // Known tracker / ad / telemetry domains
        matchDomainSet(cleanReqHost, knownTrackerDomains)?.let { matched ->
            return RequestEvaluation(
                shouldBlock = true,
                category = BlockCategory.TRACKER_DOMAIN,
                matchedRule = matched,
                isScriptMime = isScript
            )
        }

        // Third-party tracking & fingerprinting script heuristics (subresources only)
        if (!isMainFrame && isThirdPartyRequest(cleanReqHost, pageHost)) {
            fingerprintScriptPathMarkers.firstOrNull { lowerPath.contains(it) }?.let { marker ->
                return RequestEvaluation(
                    shouldBlock = true,
                    category = BlockCategory.FINGERPRINTING_SCRIPT,
                    matchedRule = marker,
                    isScriptMime = true
                )
            }

            trackingScriptPathMarkers.firstOrNull { lowerPath.contains(it) }?.let { marker ->
                return RequestEvaluation(
                    shouldBlock = true,
                    category = BlockCategory.THIRD_PARTY_TRACKING_SCRIPT,
                    matchedRule = marker,
                    isScriptMime = isScript || marker.endsWith(".js") || marker.endsWith("/js")
                )
            }

            val endpointHit = trackingPixelEndpoints.firstOrNull { ep ->
                lowerPath == ep || lowerPath.endsWith(ep) || lowerPath.startsWith("$ep/")
            }
            if (endpointHit != null && trackingQueryKeys.any { lowerQuery.contains(it) }) {
                return RequestEvaluation(
                    shouldBlock = true,
                    category = BlockCategory.THIRD_PARTY_TRACKING_SCRIPT,
                    matchedRule = endpointHit,
                    isScriptMime = isScript
                )
            }
        }

        return RequestEvaluation(shouldBlock = false, category = BlockCategory.NONE)
    }

    /**
     * Generates a document-start JavaScript shield that neutralizes common browser
     * fingerprinting APIs (Canvas readback, WebGL renderer strings, AudioContext buffer
     * probing, high-entropy hardware/battery properties, and plugin enumeration) while
     * leaving internal file:// pages and user-allowlisted hosts completely untouched.
     */
    fun buildAntiFingerprintScript(
        salt: Int = sessionSalt,
        userAllowHosts: Set<String> = emptySet()
    ): String {
        val safeAllows = userAllowHosts
            .map { it.trim().lowercase().replace("\\", "\\\\").replace("'", "\\'") }
            .filter { it.isNotEmpty() }
            .joinToString(",") { "'$it'" }

        return """
            (function() {
              try {
                if (window.__phPrivacyShieldInstalled) return;
                var proto = location && location.protocol ? location.protocol : '';
                if (proto === 'file:' || proto === 'about:' || proto === 'data:' || proto === 'blob:') return;
                var host = (location && location.hostname ? location.hostname : '').toLowerCase();
                var allowList = [$safeAllows];
                for (var i = 0; i < allowList.length; i++) {
                  if (allowList[i] && host.indexOf(allowList[i]) !== -1) return;
                }
                window.__phPrivacyShieldInstalled = true;

                var reported = {};
                var report = function(surface) {
                  try {
                    if (reported[surface]) return;
                    reported[surface] = true;
                    if (window.AndroidPrivacyShield && typeof window.AndroidPrivacyShield.reportFingerprint === 'function') {
                      window.AndroidPrivacyShield.reportFingerprint(surface, host);
                    }
                  } catch (_) {}
                };

                // Session + origin deterministic hash so fingerprint noise stays stable within a session
                var seed = ($salt) ^ 0x9e3779b9;
                for (var c = 0; c < host.length; c++) {
                  seed = Math.imul(seed ^ host.charCodeAt(c), 0x85ebca6b) | 0;
                }
                var nextNoise = function(idx) {
                  var x = Math.imul(seed ^ (idx + 1), 0x27d4eb2d) | 0;
                  x ^= x >>> 15;
                  return (x >>> 0) % 5 - 2; // -2..+2 subtle LSB shift
                };

                // 1. Canvas Fingerprinting Protection (perturbs readback copy without altering visible canvas)
                try {
                  var origGetImageData = CanvasRenderingContext2D && CanvasRenderingContext2D.prototype && CanvasRenderingContext2D.prototype.getImageData;
                  if (origGetImageData) {
                    CanvasRenderingContext2D.prototype.getImageData = function(sx, sy, sw, sh) {
                      var img = origGetImageData.apply(this, arguments);
                      try {
                        if (img && img.data && img.data.length >= 16) {
                          report('canvas');
                          var stride = Math.max(4, Math.floor(img.data.length / 16) * 4);
                          for (var k = 0; k < img.data.length; k += stride) {
                            var v = img.data[k] + nextNoise(k);
                            img.data[k] = v < 0 ? 0 : (v > 255 ? 255 : v);
                          }
                        }
                      } catch (_) {}
                      return img;
                    };
                  }

                  var cloneWithNoise = function(canvas) {
                    var copy = document.createElement('canvas');
                    copy.width = canvas.width;
                    copy.height = canvas.height;
                    var ctx = copy.getContext('2d');
                    if (ctx && canvas.width > 0 && canvas.height > 0) {
                      ctx.drawImage(canvas, 0, 0);
                      var w = Math.min(4, canvas.width);
                      var h = Math.min(4, canvas.height);
                      var patch = origGetImageData ? origGetImageData.call(ctx, 0, 0, w, h) : ctx.getImageData(0, 0, w, h);
                      if (patch && patch.data && patch.data.length >= 4) {
                        var p0 = patch.data[0] + nextNoise(7);
                        patch.data[0] = p0 < 0 ? 0 : (p0 > 255 ? 255 : p0);
                        ctx.putImageData(patch, 0, 0);
                      }
                    }
                    return copy;
                  };

                  var origToDataURL = HTMLCanvasElement.prototype.toDataURL;
                  if (origToDataURL) {
                    HTMLCanvasElement.prototype.toDataURL = function() {
                      try {
                        if (this.width > 0 && this.height > 0 && this.getContext && this.getContext('2d')) {
                          report('canvas');
                          return origToDataURL.apply(cloneWithNoise(this), arguments);
                        }
                      } catch (_) {}
                      return origToDataURL.apply(this, arguments);
                    };
                  }

                  var origToBlob = HTMLCanvasElement.prototype.toBlob;
                  if (origToBlob) {
                    HTMLCanvasElement.prototype.toBlob = function() {
                      try {
                        if (this.width > 0 && this.height > 0 && this.getContext && this.getContext('2d')) {
                          report('canvas');
                          return origToBlob.apply(cloneWithNoise(this), arguments);
                        }
                      } catch (_) {}
                      return origToBlob.apply(this, arguments);
                    };
                  }
                } catch (_) {}

                // 2. WebGL Fingerprinting Protection (normalize GPU vendor/renderer debug info)
                try {
                  var maskWebGlProto = function(protoObj) {
                    if (!protoObj || !protoObj.getParameter) return;
                    var origGetParam = protoObj.getParameter;
                    protoObj.getParameter = function(param) {
                      if (param === 0x9245) {
                        report('webgl');
                        return 'Google Inc. (Generic)';
                      }
                      if (param === 0x9246) {
                        report('webgl');
                        return 'ANGLE (Generic GPU)';
                      }
                      return origGetParam.apply(this, arguments);
                    };
                    if (protoObj.getExtension) {
                      var origGetExt = protoObj.getExtension;
                      protoObj.getExtension = function(name) {
                        if (name === 'WEBGL_debug_renderer_info') {
                          report('webgl');
                        }
                        return origGetExt.apply(this, arguments);
                      };
                    }
                  };
                  if (typeof WebGLRenderingContext !== 'undefined') maskWebGlProto(WebGLRenderingContext.prototype);
                  if (typeof WebGL2RenderingContext !== 'undefined') maskWebGlProto(WebGL2RenderingContext.prototype);
                } catch (_) {}

                // 3. AudioContext Fingerprinting Protection
                try {
                  if (typeof AudioBuffer !== 'undefined' && AudioBuffer.prototype.getChannelData) {
                    var origGetChannelData = AudioBuffer.prototype.getChannelData;
                    var audioOffset = ((seed & 0xff) / 255.0) * 1e-7;
                    AudioBuffer.prototype.getChannelData = function() {
                      var data = origGetChannelData.apply(this, arguments);
                      try {
                        if (data && data.length > 0 && !data.__phPatched) {
                          report('audio');
                          Object.defineProperty(data, '__phPatched', { value: true, enumerable: false });
                          data[0] = data[0] + audioOffset;
                        }
                      } catch (_) {}
                      return data;
                    };
                  }
                } catch (_) {}

                // 4. Hardware, Plugin, Battery & Privacy Signals
                try {
                  var defineNav = function(prop, getter) {
                    try {
                      Object.defineProperty(Navigator.prototype, prop, {
                        get: getter,
                        configurable: true
                      });
                    } catch (_) {
                      try {
                        Object.defineProperty(navigator, prop, {
                          get: getter,
                          configurable: true
                        });
                      } catch (__) {}
                    }
                  };
                  defineNav('hardwareConcurrency', function() { report('hardware'); return 4; });
                  defineNav('deviceMemory', function() { report('hardware'); return 4; });
                  defineNav('doNotTrack', function() { return '1'; });
                  defineNav('globalPrivacyControl', function() { return true; });
                  if (navigator.getBattery) {
                    Navigator.prototype.getBattery = function() {
                      report('battery');
                      return Promise.resolve({
                        charging: true,
                        chargingTime: 0,
                        dischargingTime: Infinity,
                        level: 1.0,
                        addEventListener: function() {},
                        removeEventListener: function() {}
                      });
                    };
                  }
                  defineNav('plugins', function() { report('hardware'); return []; });
                  defineNav('mimeTypes', function() { report('hardware'); return []; });
                } catch (_) {}
              } catch (_) {}
            })();
        """.trimIndent()
    }
}
