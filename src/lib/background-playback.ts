import { call, isDesktop } from './desktop';

export function keepBackgroundVideoPlaying(video: HTMLVideoElement, opacity: () => number) {
    const controller = new AbortController();
    const options = { signal: controller.signal };
    let playPending = false;
    let lastTime = video.currentTime;
    let lastProgress = performance.now();
    let lastFrame = lastProgress;
    let frameRequest: number | undefined;
    let frameRecovery: 'refreshing' | 'refreshed' | 'reloaded' | null = null;
    const watchFrame = () => {
        lastFrame = performance.now();
        frameRecovery = null;
        frameRequest = video.requestVideoFrameCallback(watchFrame);
    };
    if ('requestVideoFrameCallback' in video) watchFrame();

    const resume = async () => {
        if (controller.signal.aborted || !video.isConnected || video.error || playPending ||
            (!video.paused && !video.ended)) return;

        playPending = true;
        try {
            await video.play();
        } catch {
            // 加载完成、窗口恢复或用户交互时会再次尝试。
        } finally {
            playPending = false;
        }
    };

    for (const event of ['pause', 'ended', 'canplay']) {
        video.addEventListener(event, resume, options);
    }
    for (const event of ['pointerdown', 'keydown']) {
        document.addEventListener(event, resume, options);
    }
    for (const event of ['visibilitychange', 'resume', 'fullscreenchange']) {
        document.addEventListener(event, resume, options);
    }
    for (const event of ['focus', 'pageshow', 'resize']) {
        window.addEventListener(event, resume, options);
    }
    // A WebView can temporarily stop reporting frames while Windows resizes it.
    // Reset the stall timers so the recovery path does not hide or reload it.
    const resetResizeTimers = () => {
        lastProgress = lastFrame = performance.now();
        frameRecovery = null;
    };
    window.addEventListener('resize', resetResizeTimers, options);
    window.addEventListener('window-resize-settled', resetResizeTimers, options);

    const reloadVideo = () => {
        const position = video.currentTime;
        lastProgress = lastFrame = performance.now();
        video.addEventListener('loadedmetadata', () => {
            video.currentTime = position;
        }, { ...options, once: true });
        video.playbackRate = 1;
        video.load();
        resume();
    };

    const retryTimer = setInterval(async () => {
        resume();
        if (document.documentElement.classList.contains('window-resizing')) {
            resetResizeTimers();
            return;
        }
        const now = performance.now();
        const position = video.currentTime;
        if (document.hidden || video.paused || video.seeking || video.error ||
            video.readyState < HTMLMediaElement.HAVE_METADATA || position !== lastTime) {
            lastTime = position;
            lastProgress = now;
        }
        if (document.hidden || opacity() === 0 || video.paused ||
            video.seeking || video.readyState < HTMLMediaElement.HAVE_FUTURE_DATA) {
            lastFrame = now;
        }
        if (video.error || frameRecovery === 'refreshing') return;
        if (now - lastProgress >= 8000) {
            reloadVideo();
            return;
        }
        if (frameRequest === undefined || now - lastFrame < 2500 || now - lastProgress >= 2500 ||
            frameRecovery === 'reloaded') return;

        // 时间仍在推进时，先恢复 WebView2 出帧，避免重新下载或解码视频。
        if (!frameRecovery && isDesktop()) {
            frameRecovery = 'refreshing';
            const refreshed = await call('refresh_background_webview').catch(() => false);
            if (controller.signal.aborted || frameRecovery !== 'refreshing') return;
            frameRecovery = 'refreshed';
            if (refreshed) {
                lastFrame = performance.now();
                return;
            }
        }
        // 当窗口仍被遮挡时，不因缺少画面回调而重新加载视频。
        if (!document.hidden && document.hasFocus()) {
            frameRecovery = 'reloaded';
            reloadVideo();
        }
    }, 1000);
    resume();
    return () => {
        controller.abort();
        clearInterval(retryTimer);
        if (frameRequest !== undefined) video.cancelVideoFrameCallback(frameRequest);
    };
}

