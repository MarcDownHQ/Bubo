const assert = require("node:assert/strict");
const { execFile, execFileSync, spawn, spawnSync } = require("node:child_process");
const { once } = require("node:events");
const { X509Certificate } = require("node:crypto");
const fs = require("node:fs");
const http = require("node:http");
const os = require("node:os");
const path = require("node:path");
const readline = require("node:readline");
const { setTimeout: delay } = require("node:timers/promises");
const { promisify } = require("node:util");

const cli = process.argv[2] || "dist/bubo-nightglass";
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
        async stop(signal) {
            if (signal) child.kill(signal);
            child.stdin.end();
            assert.equal(await timeout(exit, binary + " shutdown", 5000), 0);
        },
    };
}

async function discover() {
    const bridge = start("dist/bubo-bridge", "chrome-extension://lnbekcaficdfkghlnghbbboehooncfgl/");
    let pending = Buffer.alloc(0);
    for await (const chunk of bridge.child.stdout) {
        pending = Buffer.concat([pending, chunk]);
        while (pending.length >= 4) {
            const size = pending.readUInt32LE();
            if (pending.length < size + 4) break;
            const { tvs } = JSON.parse(pending.subarray(4, size + 4));
            pending = pending.subarray(size + 4);
            if (!tvs?.length) continue;
            assert.equal(tvs.length, 1);
            const [tv] = tvs;
            assert(tv.online && !tv.paired && tv.name === "Nightglass");
            await bridge.stop();
            return tv.id;
        }
    }
    throw new Error("Missing mDNS announcement");
}

async function decode(url) {
    const { stdout } = await promisify(execFile)("ffprobe", [
        "-v", "error", "-analyzeduration", "500000", "-probesize", "1000000",
        "-read_intervals", "%+3", "-show_frames", "-show_streams",
        "-show_entries", "stream=codec_name:frame=media_type,best_effort_timestamp_time",
        "-of", "json", url,
    ], { timeout: 15000 });
    const { frames, streams } = JSON.parse(stdout);
    assert.deepEqual(streams.map(s => s.codec_name), ["h264", "opus"]);
    const times = ["video", "audio"].map(type => {
        const track = frames.filter(f => f.media_type === type);
        assert(track.length >= 55, type + " frames decoded " + track.length);
        return Number(track.at(-1).best_effort_timestamp_time);
    });
    assert(Math.abs(times[0] - times[1]) < 0.15, "A/V timestamps " + times.join(" and "));
}

function request(resource, key) {
    return fetch("http://127.0.0.1:46982/" + resource, {
        headers: { Authorization: "Bearer " + key }, signal: AbortSignal.timeout(2000),
    });
}

async function check(folder, url, legacy) {
    Object.assign(process.env, {
        HOME: folder, XDG_CONFIG_HOME: legacy ? folder : "", BUBO_HOME: folder + "/sender", NO_PROXY: "*", no_proxy: "*",
    });
    let expectedId;
    if (legacy) {
        const profile = folder + "/bubo-nightglass";
        fs.mkdirSync(profile, { recursive: true, mode: 0o700 });
        const cert = execFileSync("openssl", [
            "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256",
            "-nodes", "-days", "3650", "-subj", "/CN=Bubo Nightglass", "-keyout", profile + "/receiver.pem",
        ], { stdio: ["ignore", "pipe", "ignore"] });
        expectedId = new X509Certificate(cert).fingerprint256.replaceAll(":", "").slice(0, 16).toLowerCase();
        fs.appendFileSync(profile + "/receiver.pem", cert);
        fs.writeFileSync(profile + "/key", "ab".repeat(32), { mode: 0o600 });
    }
    const receiver = start(cli, "receive");
    const keyLine = await receiver.line();
    assert(/^Receiver key: [a-f0-9]{64}$/.test(keyLine));
    const key = keyLine.split(" ").at(-1);
    if (legacy) assert(key === "ab".repeat(32));
    assert.match(await receiver.line(), /10\.77\.0\.1/);
    const discovered = await timeout(discover(), "mDNS");
    if (legacy) assert.equal(discovered, expectedId);
    for (const resource of ["status", "live.mkv"]) {
        assert.equal((await request(resource, "wrong")).status, 401);
    }
    const pair = start(cli, "pair", "10.77.0.1:46980");
    const code = (await receiver.line()).split(" ").at(-1);
    assert.match(code, /^[0-9]{6}$/);
    pair.send(code);
    assert.match(await receiver.line(), /Allow/);
    receiver.send("allow " + code);
    const id = await pair.line();
    assert.equal(id, discovered);
    await pair.stop();
    await receiver.stop("SIGINT");

    const restarted = start(cli, "receive");
    const restartedKey = await restarted.line();
    assert(restartedKey === keyLine);
    assert.match(await restarted.line(), /10\.77\.0\.1/);
    const list = execFileSync(cli, ["list"], { timeout: 15000 });
    assert.deepEqual(JSON.parse(list), [{ id, name: "Nightglass" }]);
    console.log("Discovered, paired and listed Nightglass after restart");

    const host = start("nightglass/target/test-nightglass-host");
    host.send(key);
    host.send(url);
    const outgoing = await host.line();
    assert(outgoing.startsWith("http://127.0.0.1:") && outgoing !== url);
    const cast = start(cli, "cast", id);
    cast.send(outgoing);
    assert.equal(await cast.line(), "ready");
    for (let i = 0; i < 50; i++) {
        const response = await request("status", key);
        await response.body?.cancel();
        if (response.status === 200) break;
        assert(i < 49, "No picture");
        await delay(100);
    }
    host.send("play");
    const playback = await host.line();
    assert(playback.startsWith("http://127.0.0.1:") && !playback.includes(key));
    await decode(playback);
    await cast.stop();
    host.send("stop");
    await host.stop();
    await restarted.stop("SIGTERM");
    console.log("Decoded H.264 and Opus through both relays for " + new URL(url).pathname);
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
    assert.match(execFileSync(cli, ["--help"], { encoding: "utf8" }), /receive .*list .*pair .*cast/);
    assert.equal(spawnSync(cli, ["pair"]).status, 2);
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
        await check(folder + "/ts", url + "/fixture.ts", true);
        await check(folder + "/hls", url + "/live.m3u8", false);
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
