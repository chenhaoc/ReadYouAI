package me.ash.reader.ui.component.webview

import com.google.gson.Gson

object WebViewScript {

    private val gson = Gson()

    fun get(
        boldCharacters: Boolean,
        normalizeDarkTextColors: Boolean,
        videoFullscreenLabel: String = "⤢ Fullscreen",
        videoInlineErrorLabel: String = "Inline playback failed",
        videoOpenNativeLabel: String = "Open in native player",
    ) = """
const BR_WORD_STEM_PERCENTAGE = 0.7;
const MAX_FIXATION_PARTS = 4;
const FIXATION_LOWER_BOUND = 0
function highlightText(sentenceText) {
	return sentenceText.replace(/\p{L}+/gu, (word) => {
		const { length } = word;

		const brWordStemWidth = length > 3 ? Math.round(length * BR_WORD_STEM_PERCENTAGE) : length;

		const firstHalf = word.slice(0, brWordStemWidth);
		const secondHalf = word.slice(brWordStemWidth);
		var htmlWord = "<br-bold>";
        htmlWord += makeFixations(firstHalf);
        htmlWord += "</br-bold>";
        if (secondHalf.length) {
            htmlWord += "<br-edge>";
            htmlWord += makeFixations(secondHalf);
            htmlWord += "</br-edge>";
        }
		return htmlWord;
	});
}

function makeFixations(textContent) {
	const COMPUTED_MAX_FIXATION_PARTS = textContent.length >= MAX_FIXATION_PARTS ? MAX_FIXATION_PARTS : textContent.length;

	const fixationWidth = Math.ceil(textContent.length * (1 / COMPUTED_MAX_FIXATION_PARTS));

	if (fixationWidth === FIXATION_LOWER_BOUND) {
		return '<br-fixation fixation-strength="1">' + textContent + '</br-fixation>';
	}

	const fixationsSplits = new Array(COMPUTED_MAX_FIXATION_PARTS).fill(null).map((item, index) => {
		const wordStartBoundary = index * fixationWidth;
		const wordEndBoundary = wordStartBoundary + fixationWidth > textContent.length ? textContent.length : wordStartBoundary + fixationWidth;

		return `<br-fixation fixation-strength="` + (index + 1) + `">` + textContent.slice(wordStartBoundary, wordEndBoundary) + `</br-fixation>`;
	});

	return fixationsSplits.join('');
}

const IGNORE_NODE_TAGS = ['STYLE', 'SCRIPT', 'BR-SPAN', 'BR-FIXATION', 'BR-BOLD', 'BR-EDGE', 'SVG', 'INPUT', 'TEXTAREA'];
function parseNode(node) {
    if (!node?.parentElement?.tagName || IGNORE_NODE_TAGS.includes(node.parentElement.tagName)) {
        return;
    }
    
    if (node.nodeType === Node.TEXT_NODE && node.nodeValue.length) {
        try {
            const brSpan = document.createElement('br-span');
            brSpan.innerHTML = highlightText(node.nodeValue);
            if (brSpan.childElementCount === 0) return;
            node.parentElement.replaceChild(brSpan, node); // JiffyReader keeps the old element around, but we don't need it
        } catch (e) {
            console.error('Error parsing text node:', e);
        }
        return;
    }
    
    if (node.hasChildNodes()) [...node.childNodes].forEach(parseNode);
}

function setBold(enabled) {
    if (enabled) {
        document.body.setAttribute("br-mode", "on");
        [...document.body.childNodes].forEach(parseNode);
    } else {
        document.body.setAttribute("br-mode", "off");
    }
}

function parseComputedColor(color) {
    const match = color?.match(/rgba?\((\d+),\s*(\d+),\s*(\d+)/i);
    if (!match) return null;
    return {
        r: Number(match[1]),
        g: Number(match[2]),
        b: Number(match[3]),
    };
}

function luminanceChannel(value) {
    const normalized = value / 255;
    if (normalized <= 0.03928) return normalized / 12.92;
    return Math.pow((normalized + 0.055) / 1.055, 2.4);
}

function isDarkForeground(color) {
    const rgb = parseComputedColor(color);
    if (!rgb) return false;
    const luminance =
        0.2126 * luminanceChannel(rgb.r) +
        0.7152 * luminanceChannel(rgb.g) +
        0.0722 * luminanceChannel(rgb.b);
    return luminance < 0.2;
}

function normalizeDarkTextColors() {
    const selectors = ['[style*="color"]', 'font[color]', '[color]'].join(',');
    document.querySelectorAll(selectors).forEach((element) => {
        if (!(element instanceof HTMLElement)) return;
        if (element.closest('a, pre, code, svg, img, video, iframe, object, embed, button, input, textarea')) {
            return;
        }
        const computedColor = window.getComputedStyle(element).color;
        if (!isDarkForeground(computedColor)) return;
        const useBoldColor =
            element.closest('h1, h2, h3, h4, h5, h6, strong, b') !== null;
        element.style.setProperty(
            'color',
            useBoldColor ? 'var(--bold-text-color)' : 'var(--text-color)',
            'important'
        );
        if (element.hasAttribute('color')) {
            element.removeAttribute('color');
        }
    });
}

${if (boldCharacters) "setBold(true);" else ""}
${if (normalizeDarkTextColors) "normalizeDarkTextColors();" else ""}

var images = document.querySelectorAll("img");

images.forEach(function(img) {
    img.onload = function() {
        img.classList.add("loaded");
        console.log("Image width:", img.width, "px");
        if (img.width < 412) {
            img.classList.add("thin");
        }
    };

    img.onerror = function() {
        console.error("Failed to load image:", img.src);
    };
});

function reportContentHeight() {
    if (!window.${JavaScriptInterface.NAME}) return;
    const article = document.querySelector('article');
    const main = document.querySelector('main');
    const body = document.body;
    const html = document.documentElement;
    const measureElementHeight = (element) => {
        if (!element) return 0;
        const rectHeight = element.getBoundingClientRect ? element.getBoundingClientRect().height : 0;
        return Math.max(
            rectHeight || 0,
            element.scrollHeight || 0,
            element.offsetHeight || 0,
            element.clientHeight || 0
        );
    };
    const height = Math.max(
        measureElementHeight(article),
        measureElementHeight(main),
        measureElementHeight(body),
        measureElementHeight(html)
    );
    window.${JavaScriptInterface.NAME}.onContentHeightChanged(Math.ceil(height));
}

let scheduledHeightReport = false;
function scheduleContentHeightReport() {
    if (scheduledHeightReport) return;
    scheduledHeightReport = true;
    requestAnimationFrame(() => {
        scheduledHeightReport = false;
        reportContentHeight();
    });
}

reportContentHeight();
scheduleContentHeightReport();
window.addEventListener('load', scheduleContentHeightReport);
window.addEventListener('resize', scheduleContentHeightReport);
document.addEventListener('readystatechange', scheduleContentHeightReport);
setTimeout(scheduleContentHeightReport, 50);
setTimeout(scheduleContentHeightReport, 150);
setTimeout(scheduleContentHeightReport, 500);
setTimeout(scheduleContentHeightReport, 1000);
if (window.ResizeObserver) {
    const resizeObserver = new ResizeObserver(scheduleContentHeightReport);
    if (document.body) {
        resizeObserver.observe(document.body);
    }
    if (document.documentElement) {
        resizeObserver.observe(document.documentElement);
    }
    const article = document.querySelector('article');
    if (article) {
        resizeObserver.observe(article);
    }
    const main = document.querySelector('main');
    if (main) {
        resizeObserver.observe(main);
    }
}
if (window.MutationObserver && document.body) {
    new MutationObserver(scheduleContentHeightReport).observe(document.body, {
        childList: true,
        subtree: true,
        characterData: true,
        attributes: true,
    });
}

(function() {
    const RY_HLS_SCRIPT_URL = 'https://readyou.local/android_asset_font/hls.light.min.js';
    const RY_FULLSCREEN_LABEL = ${gson.toJson(videoFullscreenLabel)};
    const RY_INLINE_ERROR_LABEL = ${gson.toJson(videoInlineErrorLabel)};
    const RY_OPEN_NATIVE_LABEL = ${gson.toJson(videoOpenNativeLabel)};
    let ryHlsLoadPromise = null;

    function ryIsHlsSource(src, mime) {
        if ((mime || '').toLowerCase().includes('mpegurl')) return true;
        return /\.m3u8(\?|#|$)/i.test(src || '');
    }

    function ryLoadHlsScript() {
        if (window.Hls) return Promise.resolve(window.Hls);
        if (ryHlsLoadPromise) return ryHlsLoadPromise;
        ryHlsLoadPromise = new Promise((resolve, reject) => {
            const script = document.createElement('script');
            script.src = RY_HLS_SCRIPT_URL;
            script.async = true;
            script.onload = () => {
                if (window.Hls) {
                    resolve(window.Hls);
                } else {
                    ryHlsLoadPromise = null;
                    reject(new Error('Hls unavailable'));
                }
            };
            script.onerror = () => {
                ryHlsLoadPromise = null;
                reject(new Error('Failed to load hls.js'));
            };
            (document.head || document.documentElement).appendChild(script);
        });
        return ryHlsLoadPromise;
    }

    window.__ryPauseInlineVideos = function(exceptVideo) {
        const videos = document.querySelectorAll('.ry-video-inline video');
        for (let i = 0; i < videos.length; i++) {
            const v = videos[i];
            if (v !== exceptVideo && !v.paused) {
                try { v.pause(); } catch (_) {}
            }
        }
    };

    window.__ryDisposeInlineVideos = function() {
        const containers = document.querySelectorAll('.ry-video-inline');
        for (let i = 0; i < containers.length; i++) {
            const container = containers[i];
            const v = container.querySelector('video');
            if (v) {
                try { v.pause(); } catch (_) {}
                try { v.removeAttribute('src'); v.load(); } catch (_) {}
            }
            if (container._ryHls) {
                try { container._ryHls.destroy(); } catch (_) {}
                container._ryHls = null;
            }
        }
    };

    if (!window.__ryVideoVisibilityBound) {
        window.__ryVideoVisibilityBound = true;
        document.addEventListener('visibilitychange', () => {
            if (document.hidden && window.__ryPauseInlineVideos) {
                window.__ryPauseInlineVideos(null);
            }
        });
    }

    function ryOpenNativePlayer(index, video) {
        try { video.pause(); } catch (_) {}
        const posMs = Math.max(0, Math.floor((video.currentTime || 0) * 1000));
        const params = [];
        if (posMs > 0) params.push('pos=' + posMs);
        if (video.videoWidth > 0 && video.videoHeight > 0) {
            params.push('land=' + (video.videoWidth > video.videoHeight ? '1' : '0'));
        }
        const url = 'readyou-video-play://' + index + (params.length ? '?' + params.join('&') : '');
        window.location.href = url;
    }

    function ryShowErrorOverlay(container, index, video) {
        if (container.querySelector('.ry-video-error-overlay')) return;
        const overlay = document.createElement('div');
        overlay.className = 'ry-video-error-overlay';
        const label = document.createElement('div');
        label.textContent = RY_INLINE_ERROR_LABEL;
        const btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'ry-video-error-btn';
        btn.textContent = RY_OPEN_NATIVE_LABEL;
        btn.addEventListener('click', (e) => {
            e.preventDefault();
            e.stopPropagation();
            ryOpenNativePlayer(index, video);
        });
        overlay.appendChild(label);
        overlay.appendChild(btn);
        container.appendChild(overlay);
    }

    function ryMountInlineVideo(card) {
        const src = card.getAttribute('data-ry-video-src') || '';
        const poster = card.getAttribute('data-ry-video-poster') || '';
        const mime = card.getAttribute('data-ry-video-mime') || '';
        const index = card.getAttribute('data-ry-video-index') || '0';
        if (!src) {
            window.location.href = card.getAttribute('href') || ('readyou-video-play://' + index);
            return;
        }

        const container = document.createElement('div');
        container.className = 'ry-video-inline';

        const video = document.createElement('video');
        video.controls = true;
        video.playsInline = true;
        video.setAttribute('playsinline', '');
        video.setAttribute('webkit-playsinline', '');
        video.setAttribute('controlsList', 'nofullscreen');
        video.preload = 'auto';
        if (poster) {
            video.poster = poster;
        }

        video.addEventListener('play', () => {
            window.__ryPauseInlineVideos(video);
        });

        const fullscreenBtn = document.createElement('button');
        fullscreenBtn.type = 'button';
        fullscreenBtn.className = 'ry-video-fullscreen-btn';
        fullscreenBtn.textContent = RY_FULLSCREEN_LABEL;
        fullscreenBtn.addEventListener('click', (e) => {
            e.preventDefault();
            e.stopPropagation();
            ryOpenNativePlayer(index, video);
        });

        container.appendChild(video);
        container.appendChild(fullscreenBtn);
        card.replaceWith(container);
        scheduleContentHeightReport();

        function ryAttachHls(Hls) {
            if (Hls && Hls.isSupported()) {
                const hls = new Hls({ enableWorker: false });
                container._ryHls = hls;
                hls.on(Hls.Events.ERROR, (_, data) => {
                    if (data && data.fatal) {
                        try { hls.destroy(); } catch (_) {}
                        container._ryHls = null;
                        ryShowErrorOverlay(container, index, video);
                    }
                });
                video.autoplay = true;
                hls.loadSource(src);
                hls.attachMedia(video);
                video.play().catch(() => {});
                hls.on(Hls.Events.MANIFEST_PARSED, () => {
                    video.play().catch(() => {});
                });
            } else if (video.canPlayType('application/vnd.apple.mpegurl')) {
                video.src = src;
                video.play().catch(() => {});
            } else {
                ryShowErrorOverlay(container, index, video);
            }
        }

        if (ryIsHlsSource(src, mime)) {
            if (window.Hls) {
                ryAttachHls(window.Hls);
            } else {
                ryLoadHlsScript()
                    .then((Hls) => {
                        ryAttachHls(Hls);
                    })
                    .catch(() => {
                        if (video.canPlayType('application/vnd.apple.mpegurl')) {
                            video.src = src;
                            video.play().catch(() => {});
                        } else {
                            ryShowErrorOverlay(container, index, video);
                        }
                    });
            }
        } else {
            video.addEventListener('error', () => {
                ryShowErrorOverlay(container, index, video);
            });
            video.src = src;
            video.play().catch(() => {});
        }
    }

    const cards = document.querySelectorAll('a[data-ry-video-card="1"]');
    let hasHlsCard = false;
    for (let i = 0; i < cards.length; i++) {
        const card = cards[i];
        if (ryIsHlsSource(card.getAttribute('data-ry-video-src'), card.getAttribute('data-ry-video-mime'))) {
            hasHlsCard = true;
        }
        if (card.dataset.ryInlineBound === '1') continue;
        card.dataset.ryInlineBound = '1';
        card.addEventListener('click', (e) => {
            e.preventDefault();
            e.stopPropagation();
            ryMountInlineVideo(card);
        });
    }
    if (hasHlsCard) {
        ryLoadHlsScript().catch(() => {});
    }
})();
"""
}
