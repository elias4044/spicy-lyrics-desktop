(() => {
  if (globalThis.spicyPlaybackInstalled) return;
  globalThis.spicyPlaybackInstalled = true;
  let requested = false;
  let coverRequest = null;
  const clean = (text) => text?.trim() || "";
  const siteText = (selector) => clean(document.querySelector(selector)?.textContent);
  const media = () => {
    const elements = [...document.querySelectorAll("audio,video")].filter(
      (item) => Number.isFinite(item.duration) && item.duration > 0 && !item.ended
    );
    return elements.find((item) => !item.paused && !item.muted) ??
      elements.find((item) => !item.paused) ?? elements[0];
  };
  const spotifyPlayer = () => {
    if (new URL(document.baseURI).hostname !== "open.spotify.com") return null;
    const widget = document.querySelector('[data-testid="now-playing-widget"]');
    const link = widget?.querySelector('[data-testid="context-item-link"][href*="/track/"], a[href*="/track/"]');
    const button = (name) => {
      const element = document.querySelector('[data-testid="control-button-' + name + '"]');
      return element && !element.disabled && element.getAttribute("aria-disabled") !== "true" ? element : null;
    };
    const time = (name) => {
      const label = siteText('[data-testid="playback-' + name + '"]');
      return /^\d+(?::\d{2}){1,2}$/.test(label) ?
        label.split(":").reduce((seconds, part) => seconds * 60 + Number(part), 0) * 1000 : null;
    };
    const href = link?.href;
    const url = href ? new URL(href, document.baseURI) : null;
    const id = url?.origin === "https://open.spotify.com" ?
      url.pathname.match(/^\/(?:intl-[a-z-]+\/)?track\/([A-Za-z0-9]{22})\/?$/i)?.[1] : undefined;
    return {
      id, title: clean(link?.textContent),
      artist: [...(widget?.querySelectorAll('a[href*="/artist/"]') ?? [])]
        .map((item) => clean(item.textContent)).filter(Boolean).join(", "),
      cover: widget?.querySelector("img")?.currentSrc,
      duration: time("duration"), position: time("position"),
      toggle: button("playpause"), next: button("skip-forward"), previous: button("skip-back"),
    };
  };
  const coverFor = (metadata, trackKey, fallback) => {
    const distance = (item) => Math.abs((parseInt(item.sizes, 10) || 512) - 256);
    const candidates = (metadata?.artwork ?? []).filter((item) => item.src)
      .sort((a, b) => distance(a) - distance(b)).map((item) => item.src);
    if (fallback) candidates.push(fallback);
    const sources = [...new Set(candidates)].flatMap((source) => {
      try {
        const url = new URL(source, document.baseURI);
        return ["https:", "http:", "blob:", "data:"].includes(url.protocol) ? [url.href] : [];
      } catch { return []; }
    });
    const key = JSON.stringify([trackKey, sources]);
    if (coverRequest?.key !== key) {
      coverRequest?.cancel?.();
      coverRequest = { key, sentAt: 0, next: 0, attempt: 0, checkedCache: false, cached: false, loading: false };
    }
    const cover = coverRequest;
    const now = Date.now();
    if (!cover.checkedCache || cover.cached || !sources.length || cover.jpeg ||
        cover.loading || cover.attempt >= 4 || now < cover.next) return cover;
    cover.loading = true;
    const image = new Image();
    const attempt = cover.attempt++;
    let timeout;
    const cleanup = () => {
      clearTimeout(timeout);
      image.onload = image.onerror = null;
      cover.loading = false;
      cover.cancel = null;
    };
    cover.cancel = () => { cleanup(); image.removeAttribute("src"); };
    const retry = () => {
      cleanup();
      image.removeAttribute("src");
      cover.next = Date.now() + 5000;
    };
    image.crossOrigin = "anonymous";
    image.onerror = retry;
    image.onload = () => {
      if (cover.attempt !== attempt + 1) return;
      if (!image.naturalWidth || !image.naturalHeight) { retry(); return; }
      try {
        const canvas = document.createElement("canvas");
        canvas.width = canvas.height = 256;
        const size = Math.min(image.naturalWidth, image.naturalHeight);
        canvas.getContext("2d").drawImage(image, (image.naturalWidth - size) / 2,
          (image.naturalHeight - size) / 2, size, size, 0, 0, 256, 256);
        cover.jpeg = canvas.toDataURL("image/jpeg", 0.75).split(",")[1];
        cleanup();
      } catch {
        retry();
      }
    };
    timeout = setTimeout(retry, 8000);
    image.src = sources[attempt % sources.length];
    return cover;
  };
  const timer = setInterval(async () => {
    if (requested || !chrome.runtime?.id) return;
    requested = true;
    try {
      const element = media();
      const session = navigator.mediaSession;
      const metadata = session?.metadata;
      const spotify = spotifyPlayer();
      const spotifyTimeline = spotify?.duration > 0 && spotify.position !== null;
      const audio = element && (!spotifyTimeline || Math.abs(element.duration * 1000 - spotify.duration) <= 2500) ?
        element : null;
      if (!audio && !spotifyTimeline) return;
      const title = spotify?.title || clean(metadata?.title) || siteText(".ytp-title-link") ||
        (!spotify ? clean(document.title) : "");
      if (!title) return;
      // The DOM and Media Session can update on different ticks after a skip.
      const currentMetadata = spotify?.title && clean(metadata?.title) !== spotify.title ? null : metadata;
      const artist = clean(currentMetadata?.artist) || spotify?.artist || siteText("ytmusic-player-bar .byline a");
      const album = clean(currentMetadata?.album);
      const cover = coverFor(currentMetadata, JSON.stringify([title, artist, album, spotify?.id]), spotify?.cover);
      const jpeg = cover.jpeg && Date.now() - cover.sentAt > 5000 ? cover.jpeg : undefined;
      const result = await chrome.runtime.sendMessage({
        type: "spicy-playback",
        track: {
          title, artist, album, artwork: jpeg, spotifyId: spotify?.id,
          playing: audio ? !audio.paused : session?.playbackState === "playing",
          duration: spotifyTimeline ? spotify.duration : Math.round(audio.duration * 1000),
          position: audio ? Math.round(audio.currentTime * 1000) : spotify.position,
          rate: audio?.playbackRate ?? 1, seek: audio?.seekable.length > 0,
          toggle: Boolean(spotify?.toggle || audio), next: Boolean(spotify?.next), previous: Boolean(spotify?.previous),
        },
      });
      if (jpeg && result && !result.error) cover.sentAt = Date.now();
      if (result && !result.error) {
        cover.checkedCache = true;
        cover.cached = result.artworkCached === true;
      }
      if (result?.stop) {
        clearInterval(timer);
        globalThis.spicyPlaybackInstalled = false;
      } else if (result?.action === "toggle") {
        if (spotify?.toggle) spotify.toggle.click();
        else if (audio?.paused) await audio.play();
        else audio?.pause();
      } else if (result?.action === "seek" && audio) {
        audio.currentTime = Math.max(0, Math.min(audio.duration, result.position / 1000));
      } else if (result?.action === "next") {
        spotify?.next?.click();
      } else if (result?.action === "previous") {
        spotify?.previous?.click();
      }
    } catch {
      if (!chrome.runtime?.id) clearInterval(timer);
    } finally {
      requested = false;
    }
  }, 420);
})();
