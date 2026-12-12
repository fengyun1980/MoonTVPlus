/*
 * WebView 全屏补丁：Android WebView 默认不提供 Fullscreen API，
 * 播放器（ArtPlayer / xgplayer 等）检测到 document.fullscreenEnabled=false
 * 就会提示“当前环境不支持全屏”。
 * 这里把 Fullscreen API 完整补齐：进入时用固定定位铺满视口，
 * 并通知原生隐藏状态栏/导航栏，退出时还原。
 */
(function () {
    if (window.__w2aFullscreenInstalled) {
        return;
    }
    window.__w2aFullscreenInstalled = true;

    var currentElement = null;
    var savedStyle = null;
    var savedHtmlStyle = null;
    var savedAncestors = [];

    function fire(name) {
        try {
            var event = document.createEvent('Event');
            event.initEvent(name, true, false);
            document.dispatchEvent(event);
        } catch (e) {
        }
    }

    function setImportant(el, prop, value) {
        try {
            el.style.setProperty(prop, value, 'important');
        } catch (e) {
        }
    }

    // 祖先元素的 transform / filter 会让 position:fixed 失效，临时去掉
    function neutralizeAncestors(el) {
        savedAncestors = [];
        var node = el.parentElement;
        while (node && node !== document.body && node !== document.documentElement) {
            try {
                var computed = window.getComputedStyle(node);
                if (computed.transform !== 'none' || computed.filter !== 'none'
                        || computed.perspective !== 'none') {
                    savedAncestors.push([node, node.getAttribute('style')]);
                    setImportant(node, 'transform', 'none');
                    setImportant(node, 'filter', 'none');
                    setImportant(node, 'perspective', 'none');
                }
            } catch (e) {
            }
            node = node.parentElement;
        }
    }

    function restoreAncestors() {
        for (var i = 0; i < savedAncestors.length; i++) {
            var node = savedAncestors[i][0];
            var style = savedAncestors[i][1];
            if (style === null) {
                node.removeAttribute('style');
            } else {
                node.setAttribute('style', style);
            }
        }
        savedAncestors = [];
    }

    function applyStyles(el) {
        savedStyle = el.getAttribute('style');
        savedHtmlStyle = document.documentElement.getAttribute('style');
        neutralizeAncestors(el);

        setImportant(el, 'position', 'fixed');
        setImportant(el, 'top', '0');
        setImportant(el, 'left', '0');
        setImportant(el, 'right', '0');
        setImportant(el, 'bottom', '0');
        setImportant(el, 'width', '100vw');
        setImportant(el, 'height', '100vh');
        setImportant(el, 'max-width', 'none');
        setImportant(el, 'max-height', 'none');
        setImportant(el, 'margin', '0');
        setImportant(el, 'padding', '0');
        setImportant(el, 'transform', 'none');
        setImportant(el, 'z-index', '2147483647');
        setImportant(el, 'background', '#000');

        var videos = el.tagName === 'VIDEO' ? [el] : el.querySelectorAll('video');
        for (var i = 0; i < videos.length; i++) {
            setImportant(videos[i], 'width', '100%');
            setImportant(videos[i], 'height', '100%');
            setImportant(videos[i], 'object-fit', 'contain');
        }
        setImportant(document.documentElement, 'overflow', 'hidden');
    }

    function restoreStyles(el) {
        if (savedStyle === null) {
            el.removeAttribute('style');
        } else {
            el.setAttribute('style', savedStyle);
        }
        if (savedHtmlStyle === null) {
            document.documentElement.removeAttribute('style');
        } else {
            document.documentElement.setAttribute('style', savedHtmlStyle);
        }
        restoreAncestors();
        savedStyle = null;
        savedHtmlStyle = null;
    }

    function fireOn(target, name) {
        try {
            var event = document.createEvent('Event');
            event.initEvent(name, false, false);
            target.dispatchEvent(event);
        } catch (e) {
        }
    }

    function callNative(method, arg) {
        try {
            if (window.W2AFullscreen && typeof window.W2AFullscreen[method] === 'function') {
                if (arg === undefined) {
                    window.W2AFullscreen[method]();
                } else {
                    window.W2AFullscreen[method](arg);
                }
            }
        } catch (e) {
        }
    }

    function enter(target) {
        var el = target || document.body;
        if (!el) {
            return;
        }
        if (currentElement === el) {
            return;
        }
        if (currentElement) {
            exit();
        }
        currentElement = el;
        applyStyles(el);
        callNative('enter');
        fire('fullscreenchange');
        fire('webkitfullscreenchange');
        fireOn(el, 'fullscreenchange');
        fireOn(el, 'webkitfullscreenchange');
    }

    function exit() {
        if (!currentElement) {
            return;
        }
        var el = currentElement;
        currentElement = null;
        restoreStyles(el);
        callNative('exit');
        fire('fullscreenchange');
        fire('webkitfullscreenchange');
        fireOn(el, 'fullscreenchange');
        fireOn(el, 'webkitfullscreenchange');
    }

    window.__w2aExitFullscreen = exit;
    window.__w2aIsFullscreen = function () {
        return currentElement !== null;
    };

    var requestFullscreen = function () {
        enter(this);
        return Promise.resolve();
    };
    var exitFullscreen = function () {
        exit();
        return Promise.resolve();
    };

    var elementProto = Element.prototype;
    var elementMethods = ['requestFullscreen', 'webkitRequestFullscreen', 'webkitRequestFullScreen',
        'mozRequestFullScreen', 'msRequestFullscreen'];
    for (var i = 0; i < elementMethods.length; i++) {
        try {
            Object.defineProperty(elementProto, elementMethods[i], {
                value: requestFullscreen, writable: true, configurable: true
            });
        } catch (e) {
        }
    }

    var documentProto = Document.prototype;
    var documentMethods = ['exitFullscreen', 'webkitExitFullscreen', 'webkitCancelFullScreen',
        'mozCancelFullScreen', 'msExitFullscreen'];
    for (var j = 0; j < documentMethods.length; j++) {
        try {
            Object.defineProperty(documentProto, documentMethods[j], {
                value: exitFullscreen, writable: true, configurable: true
            });
            Object.defineProperty(document, documentMethods[j], {
                value: exitFullscreen, writable: true, configurable: true
            });
        } catch (e) {
        }
    }

    function defineBoolean(target, name) {
        try {
            Object.defineProperty(target, name, {
                get: function () {
                    return true;
                }, configurable: true
            });
        } catch (e) {
        }
    }

    function defineElement(target, name) {
        try {
            Object.defineProperty(target, name, {
                get: function () {
                    return currentElement;
                }, configurable: true
            });
        } catch (e) {
        }
    }

    defineBoolean(documentProto, 'fullscreenEnabled');
    defineBoolean(documentProto, 'webkitFullscreenEnabled');
    defineBoolean(document, 'fullscreenEnabled');
    defineBoolean(document, 'webkitFullscreenEnabled');
    defineElement(documentProto, 'fullscreenElement');
    defineElement(documentProto, 'webkitFullscreenElement');
    defineElement(documentProto, 'webkitCurrentFullScreenElement');
    defineElement(document, 'fullscreenElement');
    defineElement(document, 'webkitFullscreenElement');

    try {
        var videoProto = HTMLVideoElement.prototype;
        Object.defineProperty(videoProto, 'webkitEnterFullscreen', {
            value: function () {
                enter(this);
            }, writable: true, configurable: true
        });
        Object.defineProperty(videoProto, 'webkitEnterFullScreen', {
            value: function () {
                enter(this);
            }, writable: true, configurable: true
        });
        Object.defineProperty(videoProto, 'webkitExitFullscreen', {
            value: function () {
                exit();
            }, writable: true, configurable: true
        });
        defineBoolean(videoProto, 'webkitSupportsFullscreen');
        try {
            Object.defineProperty(videoProto, 'webkitDisplayingFullscreen', {
                get: function () {
                    return currentElement === this;
                }, configurable: true
            });
        } catch (e) {
        }
    } catch (e) {
    }

    // 屏幕方向锁定：交给原生旋转，避免播放器调用失败导致报错
    try {
        if (window.screen && screen.orientation) {
            screen.orientation.lock = function (type) {
                callNative('lockOrientation', type || 'landscape');
                return Promise.resolve();
            };
            screen.orientation.unlock = function () {
                callNative('unlockOrientation');
            };
        }
    } catch (e) {
    }

    window.addEventListener('pagehide', exit);
    window.addEventListener('beforeunload', exit);
})();
