const assert = require("node:assert/strict");
const { execFileSync, spawn, spawnSync } = require("node:child_process");
const { once } = require("node:events");
const fs = require("node:fs");
const http = require("node:http");
const os = require("node:os");
const path = require("node:path");
const readline = require("node:readline");
const { setTimeout: delay } = require("node:timers/promises");
const { FakeTV, ogg } = require("../../test/tv.cjs");

const cli = process.argv[2] || "dist/bubo-nightglass";
const phoneCode = "12345678";
const phonePath = "/" + "cd".repeat(16) + "/live.m3u8";
const children = new Set();

async function timeout(promise, label, ms = 20000) {
    let timer;
    try {
        return await Promise.race([promise, new Promise((_, reject) => {
            timer = setTimeout(() => reject(new Error("Timed out waiting for " + label)), ms);
        })]);
    } finally {
        clearTimeout(timer);
    }
}

function start(binary, ...args) {
    const child = spawn(binary, args, { stdio: ["pipe", "pipe", "inherit"] });
    children.add(child);
    const exit = once(child, "close").then(([code]) => {
        children.delete(child);
        return code;
    });
    let lines;
    return {
        child,
        send: (text) => child.stdin.write(text + "\n"),
        async line() {
            lines ??= readline.createInterface({ input: child.stdout })[Symbol.asyncIterator]();
            const { done, value } = await timeout(lines.next(), binary + " " + args[0]);
            assert(!done, binary + " exited early during " + args[0]);
            return value;
        },
        async stop() {
            child.stdin.end();
            assert.equal(await timeout(exit, binary + " shutdown", 5000), 0);
        },
    };
}

function decode(folder, { samples }) {
    const tracks = [1, 2].map(type => samples.filter(s => s.type === type));
    const [video, audio] = tracks.map(track => track.map(s => s.data));
    for (const [codec, data] of [["h264", Buffer.concat(video)], ["opus", ogg(audio)]]) {
        const file = folder + "/received." + codec;
        fs.writeFileSync(file, data);
        const { streams } = JSON.parse(execFileSync("ffprobe", [
            "-v", "error", "-count_frames", "-show_entries", "stream=codec_name,nb_read_frames", "-of", "json", file,
        ], { timeout: 15000 }));
        assert.deepEqual(streams.map(s => s.codec_name), [codec]);
        assert(streams[0].nb_read_frames >= 55, codec + " frames decoded " + streams[0].nb_read_frames);
    }
    const times = tracks.map(track => track.at(-1).pts / 1e6);
    assert(Math.abs(times[0] - times[1]) < 0.15, "A/V timestamps " + times.join(" and "));
}

async function check(folder, url) {
    fs.mkdirSync(folder);
    Object.assign(process.env, { HOME: folder, BUBO_HOME: folder + "/sender", NO_PROXY: "*", no_proxy: "*" });
    const tv = new FakeTV(folder);
    const phone = http.createServer((req, res) => {
        assert.equal(req.url, "/status");
        assert(Math.abs(Date.now() - req.headers["x-bubo-time"]) < 10000);
        const allowed = req.headers.authorization === "Bearer " + phoneCode;
        res.writeHead(allowed ? 200 : 403).end(allowed ? phonePath : "");
    });
    try {
        const pair = start(cli, "pair", "127.0.0.1:" + await tv.listen());
        const [digits] = await timeout(once(tv, "code"), "pairing code");
        pair.send(digits);
        const id = await pair.line();
        assert.equal(id, tv.fingerprint.toString("hex").slice(0, 16));
        await pair.stop();
        const list = execFileSync(cli, ["list"], { timeout: 15000 });
        assert.deepEqual(JSON.parse(list), [{ id, name: "Test TV" }]);
        console.log("Paired and listed the TV");

        const host = start("nightglass/target/test-nightglass-host");
        for (const text of ["127.0.0.1", phoneCode, url]) host.send(text);
        const outgoing = await host.line();
        assert(outgoing.startsWith("http://127.0.0.1:") && outgoing !== url);
        phone.listen(46984, "127.0.0.1");
        await once(phone, "listening");
        host.send("play");
        assert.equal(await host.line(), "http://127.0.0.1:46984" + phonePath);
        console.log("Resolved the phone playlist");

        const cast = start(cli, "cast", id);
        cast.send(outgoing);
        assert.equal(await cast.line(), "ready");
        const [received] = tv.casts;
        for (let i = 0; !(received.samples.at(-1)?.pts > 3e6); i++) {
            assert(i < 100, "Incomplete cast");
            await delay(100);
        }
        await cast.stop();
        host.send("stop");
        await host.stop();
        decode(folder, received);
        console.log("Decoded H.264 and Opus through the relay for " + new URL(url).pathname);
    } finally {
        tv.close();
        phone.close();
        phone.closeAllConnections();
    }
}

function verifyInstall(folder) {
    const bin = folder + "/bin";
    fs.mkdirSync(bin);
    const link = folder + "/bubo-nightglass";
    fs.copyFileSync(cli, bin + "/bubo-nightglass");
    fs.symlinkSync(bin + "/bubo-nightglass", link);
    const options = {
        cwd: folder,
        env: {
            HOME: folder, PATH: bin, BUBO_HOME: folder + "/clean",
            LLVM_PROFILE_FILE: process.env.LLVM_PROFILE_FILE,
        },
        timeout: 15000,
    };
    const missing = spawnSync(link, ["list"], options);
    assert.equal(missing.status, 1);
    assert.equal(missing.stdout.length, 0);
    fs.copyFileSync("dist/bubo-bridge", bin + "/bubo-bridge");
    assert.deepEqual(JSON.parse(execFileSync(link, ["list"], options)), []);
    const secret = "fe".repeat(16);
    const rejected = spawnSync(link, ["cast", "ab".repeat(8)], {
        ...options, input: "https://example.com/" + secret + "/0.ts\n",
    });
    assert.equal(rejected.status, 1);
    assert.equal(rejected.stdout.length, 0);
    assert(!rejected.stderr.includes(secret));
}

async function main() {
    assert.match(execFileSync(cli, ["--help"], { encoding: "utf8" }), /bubo-nightglass list .*pair .*cast/);
    for (const args of [[], ["pair"], ["receive"]]) assert.equal(spawnSync(cli, args).status, 2);
    assert.equal(spawnSync(cli, ["cast", "invalid"], { input: "https://example.com\n" }).status, 1);
    const fixture = execFileSync("ffmpeg", [
        "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=480x270:rate=30",
        "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000", "-t", "16",
        "-c:v", "libx264", "-preset", "ultrafast", "-c:a", "aac", "-f", "mpegts", "-",
    ], { maxBuffer: 16 * 1024 * 1024 });
    const playlist = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:16\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:16,\nfixture.ts\n#EXT-X-ENDLIST\n";
    const server = http.createServer((req, res) => {
        assert.equal(req.headers["x-test"], "fixture");
        const manifest = req.url === "/live.m3u8";
        assert(manifest || req.url === "/fixture.ts");
        res.setHeader("Content-Type", manifest ? "application/vnd.apple.mpegurl" : "video/mp2t");
        res.end(manifest ? playlist : fixture);
    });
    const folder = fs.mkdtempSync(path.join(os.tmpdir(), "nightglass-"));
    try {
        verifyInstall(folder);
        server.listen(0, "127.0.0.1");
        await once(server, "listening");
        const url = "http://127.0.0.1:" + server.address().port;
        await check(folder + "/ts", url + "/fixture.ts");
        await check(folder + "/hls", url + "/live.m3u8");
    } finally {
        for (const child of children) child.kill("SIGKILL");
        server.close();
        server.closeAllConnections();
        fs.rmSync(folder, { recursive: true, force: true });
    }
}

main().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
