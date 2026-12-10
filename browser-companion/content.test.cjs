const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");

module.exports = async function run() {
  const source = fs.readFileSync(__dirname + "/content.js", "utf8");
  function setup(cached = false) {
    let time = 0;
    let tick;
    let nextTimer = 1;
    const timeouts = new Map();
    const images = [];
    const messages = [];
    const metadata = { title: "song", artist: "artist", album: "album",
      artwork: [{ src: "https://example.com/cover.jpg", sizes: "256x256" }] };
    const audio = { duration: 100, paused: false, muted: false, currentTime: 5,
      playbackRate: 1, seekable: { length: 1 } };
    class Image {
      constructor() { images.push(this); this.naturalWidth = this.naturalHeight = 256; }
      removeAttribute() {}
    }
    vm.runInNewContext(source, {
      Image, URL, Date: { now: () => time },
      setInterval(callback) { tick = callback; return 1; }, clearInterval() {},
      setTimeout(callback, delay) { const id = nextTimer++; timeouts.set(id, { callback, at: time + delay }); return id; },
      clearTimeout(id) { timeouts.delete(id); },
      navigator: { mediaSession: { metadata } },
      chrome: { runtime: { id: "test", async sendMessage(message) {
        messages.push(message);
        return { artworkCached: cached || Boolean(message.track.artwork) };
      } } },
      document: { baseURI: "https://example.com/", querySelectorAll: () => [audio], querySelector: () => null,
        createElement: () => ({ getContext: () => ({ drawImage() {} }), toDataURL: () => "data:image/jpeg;base64,aW1hZ2U=" }) },
    });
    return { images, messages, metadata, tick: () => tick(), advance(delta) {
      time += delta;
      for (const [id, timer] of [...timeouts]) if (timer.at <= time) {
        timeouts.delete(id); timer.callback();
      }
    } };
  }

  const failure = setup();
  await failure.tick();
  assert.equal(failure.images.length, 0, "Probe the desktop cache before fetching");
  await failure.tick();
  for (let attempt = 0; attempt < 4; attempt++) {
    assert.equal(failure.images.length, attempt + 1);
    failure.images.at(-1).onerror();
    failure.advance(4999);
    await failure.tick();
    assert.equal(failure.images.length, attempt + 1, "Wait five seconds after each failure");
    failure.advance(1);
    await failure.tick();
  }
  failure.advance(60_000);
  await failure.tick();
  assert.equal(failure.images.length, 4, "Stop after the initial attempt and three retries");
  failure.metadata.title = "another song";
  await failure.tick();
  await failure.tick();
  assert.equal(failure.images.length, 5, "A new track gets its own retry budget");

  const cached = setup(true);
  await cached.tick();
  await cached.tick();
  assert.equal(cached.images.length, 0, "A persistent desktop cache hit needs no image request");

  const success = setup();
  await success.tick();
  await success.tick();
  success.images[0].onload();
  success.advance(6000);
  await success.tick();
  assert.equal(success.messages.at(-1).track.artwork, "aW1hZ2U=");
  success.advance(30_000);
  await success.tick();
  assert.equal(success.images.length, 1, "Successful artwork is not fetched again");

  const timeout = setup();
  await timeout.tick();
  await timeout.tick();
  timeout.advance(8000);
  await timeout.tick();
  assert.equal(timeout.images.length, 1);
  timeout.advance(5000);
  await timeout.tick();
  assert.equal(timeout.images.length, 2, "Stalled image loads are retried without overlap");

  const spotifyId = "0123456789ABCDEFGHIJKL";
  const clicks = [];
  let spotifyTick;
  let spotifyTrack;
  const button = (name) => ({ getAttribute: () => null, click: () => clicks.push(name) });
  const selectors = {
    '[data-testid="now-playing-widget"]': {
      querySelector: (selector) => selector === "img" ? null :
        { href: "https://open.spotify.com/intl-sv/track/" + spotifyId, textContent: "Playing song" },
      querySelectorAll: () => [{ textContent: "Playing artist" }],
    },
    '[data-testid="playback-position"]': { textContent: "1:03" },
    '[data-testid="playback-duration"]': { textContent: "3:07" },
    '[data-testid="control-button-skip-forward"]': button("next"),
    '[data-testid="control-button-skip-back"]': button("previous"),
    '[data-testid="control-button-playpause"]': button("toggle"),
  };
  vm.runInNewContext(source, {
    URL, setInterval(callback) { spotifyTick = callback; },
    navigator: { mediaSession: { playbackState: "playing", metadata: { title: "Previous song", artist: "Wrong artist" } } },
    chrome: { runtime: { id: "test", async sendMessage(message) {
      spotifyTrack = message.track;
      return { artworkCached: true, action: "next" };
    } } },
    document: {
      baseURI: "https://open.spotify.com/track/ZYXWVUTSRQPONMLKJIHGFE",
      querySelectorAll: () => [],
      querySelector: (selector) => selectors[selector] ?? null,
    },
  });
  await spotifyTick();
  assert.equal(spotifyTrack.spotifyId, spotifyId, "Use the playing track ID, not the page URL");
  assert.equal(spotifyTrack.artist, "Playing artist", "Ignore metadata from a previous track");
  assert.equal(spotifyTrack.duration, 187_000);
  assert.equal(spotifyTrack.position, 63_000);
  assert.equal(spotifyTrack.seek, false);
  assert.equal(spotifyTrack.playing, true);
  assert.deepEqual(clicks, ["next"]);
  return "Passed browser artwork and Spotify Web Player tests.";
};

if (require.main === module) module.exports().then(console.log).catch((error) => {
  console.error(error);
  process.exitCode = 1;
});
