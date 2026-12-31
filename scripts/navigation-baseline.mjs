#!/usr/bin/env node
// Measures navigation guidance on a dedicated server with real clients. See "Navigation guidance" in docs/Performance.md.
import { spawn } from 'node:child_process';
import { createHash, randomUUID } from 'node:crypto';
import { createWriteStream, existsSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { parseArgs } from 'node:util';
import { setTimeout as sleep } from 'node:timers/promises';

const root = resolve(dirname(new URL(import.meta.url).pathname), '..');
const { positionals: [command], values: options } = parseArgs({
    allowPositionals: true,
    options: {
        work: { type: 'string', default: join(root, 'build/navigation-baseline/run') },
        map: { type: 'string' },
        players: { type: 'string', default: '1' },
        // Each cold sample needs its own match. Start 0 is the first player in plans.json.
        starts: { type: 'string', default: '0' },
        first: { type: 'string', default: 'MEETING,RETURN_HOME' },
        wait: { type: 'string', default: '120' },
        fps: { type: 'string', default: '260' },
        port: { type: 'string', default: '28750' },
        java: { type: 'string' },
        label: { type: 'string' },
    },
});
const work = resolve(options.work);
// The clients' own runtime directory also keeps them away from the desktop's Discord socket.
const runtime = join(work, 'runtime');
const port = Number(options.port);
const rosterSize = 6;
const names = Array.from({ length: rosterSize }, (_, index) => `VeiledDev${index + 1}`);
const children = [];

function offlineUuid(name) {
    const hash = createHash('md5').update(`OfflinePlayer:${name}`).digest();
    hash[6] = hash[6] & 0x0f | 0x30;
    hash[8] = hash[8] & 0x3f | 0x80;
    return hash.toString('hex').replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5');
}

function write(path, text) {
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, text);
}

function launch(name, directory, heap, extra, environment) {
    const launcher = JSON.parse(readFileSync(join(root, `build/navigation-baseline/${name}.json`), 'utf8'));
    mkdirSync(directory, { recursive: true });
    const child = spawn(options.java ?? launcher.java, [...launcher.jvm, `-Xmx${heap}`, launcher.main, ...launcher.args, ...extra], {
        cwd: directory,
        env: { ...process.env, LD_LIBRARY_PATH: `/run/opengl-driver/lib:${launcher.libraries}`, ALSOFT_DRIVERS: 'null', ...environment },
        stdio: ['pipe', 'pipe', 'pipe'],
    });
    children.push(child);
    const log = createWriteStream(join(directory, 'console.log'));
    child.stdout.pipe(log);
    child.stderr.pipe(log);
    return child;
}

function collectLines(child) {
    const lines = [];
    let partial = '';
    child.stdout.on('data', data => {
        const parts = (partial + data).split('\n');
        partial = parts.pop();
        lines.push(...parts);
    });
    return lines;
}

async function until(description, check, timeoutMs = 60_000, everyMs = 50) {
    const deadline = Date.now() + timeoutMs;
    while (true) {
        const value = await check();
        if (value) return value;
        if (Date.now() > deadline) throw new Error(`Timed out waiting for ${description}`);
        await sleep(everyMs);
    }
}

async function expectLine(source, pattern, from, timeoutMs = 60_000, rejected) {
    let next = from;
    return until(`output ${pattern}`, () => {
        for (; next < source.lines.length; next++) {
            const match = source.lines[next].match(pattern);
            if (match) return match;
            if (rejected?.test(source.lines[next])) throw new Error(source.lines[next]);
        }
        if (source.child.exitCode !== null) throw new Error(`The process exited while waiting for ${pattern}`);
    }, timeoutMs);
}

class Server {
    static async start() {
        const directory = join(work, 'server');
        rmSync(join(directory, 'world'), { recursive: true, force: true });
        write(join(directory, 'eula.txt'), 'eula=true\n');
        write(join(directory, 'server.properties'), [
            'online-mode=false', 'server-ip=127.0.0.1', `server-port=${port}`, 'level-type=minecraft\\:flat', 'generate-structures=false',
            'difficulty=peaceful', 'view-distance=10', 'simulation-distance=10', 'spawn-protection=0', 'pause-when-empty-seconds=-1',
        ].join('\n') + '\n');
        write(join(directory, 'whitelist.json'), JSON.stringify(names.map(name => ({ uuid: offlineUuid(name), name }))));
        write(join(directory, 'ops.json'), JSON.stringify([{ uuid: offlineUuid(names[0]), name: names[0], level: 4, bypassesPlayerLimit: false }]));
        write(join(directory, 'config/voicechat/voicechat-server.properties'), 'enable_groups=false\nport=-1\n');
        write(join(directory, 'mods/navigation-baseline-probe.jar'), readFileSync(join(root, 'build/navigation-baseline/navigation-baseline-probe.jar')));
        write(join(directory, 'config/veiled-lan.properties'), 'enabled=false\n');
        const server = new Server();
        server.directory = directory;
        server.child = launch('runServer', directory, '4G', []);
        server.lines = collectLines(server.child);
        await server.expect(/Done \(/, 0, 180_000);
        return server;
    }

    expect(pattern, from, timeoutMs, rejected) { return expectLine(this, pattern, from, timeoutMs, rejected); }

    send(line) {
        this.child.stdin.write(`${line}\n`);
        return this.lines.length;
    }

    run(line, pattern, timeoutMs, rejected) { return this.expect(pattern, this.send(line), timeoutMs, rejected); }

    // The lobby rejects commands while an earlier change is still being saved.
    async persist(line, pattern) {
        await until(`"${line}"`, () => this.run(line, pattern, 1500).catch(() => null), 60_000, 250);
    }

    async report() {
        const match = await this.run('veiled debug performance export', /Performance report: (\S+\.json)/);
        return JSON.parse(readFileSync(resolve(this.directory, match[1]), 'utf8'));
    }

    async stop() {
        this.send('stop');
        await until('the server to stop', () => this.child.exitCode !== null, 45_000).catch(failure => {
            console.log(failure.message);
            this.child.kill('SIGKILL');
        });
    }
}

class Client {
    static async start(name, display) {
        const client = new Client();
        client.name = name;
        client.directory = join(work, `client-${name}`);
        client.display = display;
        for (const stale of ['baseline', 'cache/veiled']) rmSync(join(client.directory, stale), { recursive: true, force: true });
        mkdirSync(join(client.directory, 'baseline'), { recursive: true });
        write(join(client.directory, 'mods/navigation-baseline-probe.jar'),
            readFileSync(join(root, 'build/navigation-baseline/navigation-baseline-probe.jar')));
        write(join(client.directory, 'options.txt'), [
            'enableVsync:false', `maxFps:${options.fps}`, 'inactivityFpsLimit:"minimized"', 'pauseOnLostFocus:false', 'renderDistance:10',
            'simulationDistance:10', 'preferredGraphicsBackend:"opengl"', 'tutorialStep:none', 'onboardAccessibility:false', 'soundCategory_master:0.0',
        ].join('\n') + '\n');
        write(join(client.directory, 'config/iris.properties'), 'enableShaders=false\n');
        write(join(client.directory, 'config/voicechat/voicechat-client.properties'), 'disabled=true\nonboarding_finished=true\n');
        client.child = launch('runClient', client.directory, '2G',
            ['--username', name, '--width', '1280', '--height', '720', '--quickPlayMultiplayer', `127.0.0.1:${port}`],
            { XDG_RUNTIME_DIR: runtime, TMPDIR: runtime, WAYLAND_DISPLAY: display, SDL_VIDEODRIVER: 'wayland', DISPLAY: '' });
        client.lines = collectLines(client.child);
        await until(`${name} to join`, async () => {
            if (client.child.exitCode !== null) throw new Error(`${name} exited during startup`);
            return existsSync(join(client.directory, 'console.log')) && (await client.ask('state', {}, 2000).catch(() => null))?.grounded;
        }, 180_000, 500);
        return client;
    }

    async ask(action, parameters = {}, timeoutMs = 30_000) {
        const id = randomUUID();
        const pending = join(this.directory, 'baseline', `${id}.request`);
        writeFileSync(pending, JSON.stringify({ id, action, ...parameters }));
        renameSync(pending, join(this.directory, 'baseline/request.json'));
        const answer = join(this.directory, 'baseline', `${id}.json`);
        await until(`${this.name} to answer ${action}`, () => existsSync(answer), timeoutMs, 5);
        const value = JSON.parse(readFileSync(answer, 'utf8'));
        rmSync(answer);
        return value;
    }

    async stop() {
        if (this.child.exitCode !== null) return;
        this.child.kill('SIGTERM');
        await until(`${this.name} to stop`, () => this.child.exitCode !== null || this.child.signalCode !== null, 30_000);
    }
}

// Headless Weston keeps the windows off the desktop while the clients still render on the GPU.
async function display() {
    rmSync(runtime, { recursive: true, force: true });
    mkdirSync(runtime, { recursive: true, mode: 0o700 });
    const child = spawn('weston', ['--backend=headless', '--renderer=gl', '--socket=display', '--width=1280', '--height=720', '--idle-time=0'],
        { env: { ...process.env, XDG_RUNTIME_DIR: runtime }, stdio: 'ignore' });
    children.push(child);
    const socket = join(runtime, 'display');
    await until('Weston', () => existsSync(socket), 10_000);
    return socket;
}

async function publish() {
    const server = await Server.start();
    const editor = await Client.start(names[0], await display());
    const source = options.map, target = `${source}-baseline`;
    const run = line => editor.ask('command', { line: `veiled ${line}` });
    console.log(`Cloning ${source} into ${target}`);
    const lobby = (await editor.ask('state')).dimension;
    const cloning = editor.lines.length;
    await run(`map clone ${source} ${target}`);
    await expectLine(editor, /\[CHAT\] Loading the map clone/, cloning, 30_000, /\[CHAT\] Could not complete/);
    await until('the editor to open', async () => (await editor.ask('state')).dimension !== lobby, 300_000, 500);
    await sleep(5000);
    const results = [];
    for (const kind of ['first', 'repeat']) {
        await server.run('veiled debug performance reset', /observations reset/);
        const started = performance.now();
        const from = editor.lines.length;
        await run('editor save');
        await expectLine(editor, /\[CHAT\] Map saved\./, from, 1_800_000, /\[CHAT\] .*(fail|incorrect|invalid|not |error)/i);
        const report = await server.report();
        results.push({ kind, saveMs: performance.now() - started, report });
        console.log(kind, JSON.stringify(report.publications.map(({ diagnostics, ...rest }) => rest)));
    }
    write(join(work, 'results', `publish-${source}.json`), JSON.stringify(results));
    await run('editor exit');
    await sleep(5000);
    await editor.stop();
    await server.stop();
}

const mean = metric => metric ? metric.totalMs / metric.count : null;
const micros = ms => ms === null || ms === undefined ? null : Math.round(ms * 1000);
const round = value => value === null || value === undefined ? null : Math.round(value * 10) / 10;

// Time from a teleport to the first route that differs from the one shown before it.
function rerouteMs(timeline) {
    const moved = timeline.findIndex(({ teleports }, index) => index > 0 && teleports !== timeline[0].teleports);
    const next = timeline.slice(moved).find(({ route }) => route && route.generation !== timeline[0].route?.generation);
    return moved > 0 && timeline[0].route && next ? next.ms - timeline[moved].ms : null;
}

// Lookup times are in microseconds, everything else in milliseconds or KiB. The raw reports stay in the results file.
function summarise({ match, step, player, client, server }) {
    const wall = client.wall;
    return {
        match, step, player,
        firstRoute: round(mean(wall.NAVIGATION_FIRST_ROUTE)), firstDraw: round(mean(wall.NAVIGATION_FIRST_DRAW)),
        reroute: round(rerouteMs(client.timeline)), lookupMean: micros(mean(wall.NAVIGATION_LOOKUP)), lookupMax: micros(wall.NAVIGATION_LOOKUP?.maxMs),
        drawWait: round(wall.NAVIGATION_ROUTE_DRAW_WAIT?.totalMs), status: client.status,
        downloadKiB: round(client.fragmentBytes / 1024), frameP50: round(client.frames?.p50Ms), frameP99: round(client.frames?.p99Ms),
        frameMax: round(client.frames?.maxMs), tickMean: round(server?.tick.meanMs), tickMax: round(server?.tick.maxMs),
    };
}

function tick(report) {
    const stage = report.stages.find(({ stage }) => stage === 'SERVER_TICK');
    const metric = stage.wall.count ? stage.wall : stage.execution;
    return { count: metric.count, meanMs: metric.totalNanos / metric.count / 1e6, maxMs: metric.maximumNanos / 1e6 };
}

async function run() {
    const plan = JSON.parse(readFileSync(join(root, 'scripts/navigation-baseline/plans.json'), 'utf8'))[options.map];
    const server = await Server.start();
    const socket = await display();
    const clients = [];
    for (const [index, name] of names.entries()) {
        const playing = index < Number(options.players);
        const known = playing ? null : (await server.run(`veiled participants include ${name}`, /Set \w+ participation|not a known/))[0];
        if (!playing && known.startsWith('Set')) continue;

        // The roster only accepts players who have joined this server before.
        const client = await Client.start(name, socket);
        await server.persist(`veiled participants include ${name}`, /Set \w+ participation/);
        if (playing) clients.push(client);
        else await client.stop();
    }
    server.send(`veiled roster preset apply auto_standard ${rosterSize}`);
    await sleep(3000);
    await server.persist(`veiled map select ${options.map}`, /Selected map/);
    for (const setting of ['freeDayTicks', 'meetingPositioningTicks', 'returnHomeTicks', 'meetingTicks'])
        await server.persist(`veiled settings set ${setting} 20m`, /Updated custom game setting/);

    const all = action => Promise.all(clients.map(action));
    const states = () => all(client => client.ask('state'));
    const phase = name => until(name, async () => (await states()).every(state => state.phase === name), 120_000, 100);
    const samples = [], loads = [];

    // Skips stop at a phase whose own work is still settling, so the script asks again until the phase arrives.
    async function advance(name) {
        await until(name, async () => {
            if ((await states()).every(state => state.phase === name)) return true;
            server.send('veiled match phase skip');
            await sleep(1000);
        }, 180_000, 100);
    }

    async function reset() {
        await server.run('veiled debug performance reset', /observations reset/);
        await all(client => client.ask('reset'));
    }

    async function sample(match, step) {
        const reports = await all(client => client.ask('report'));
        const serverReport = await server.report();
        for (const [index, client] of reports.entries()) {
            const entry = { match, step, player: names[index], client, server: { tick: tick(serverReport), report: index === 0 ? serverReport : undefined } };
            samples.push(entry);
            console.log(JSON.stringify(summarise(entry)));
        }
    }

    async function guided(match, step, begin, shownYet = state => state.firstDraws > 0) {
        await reset();
        begin();
        const shown = await until('the route', async () => (await states()).every(shownYet), Number(options.wait) * 1000).then(() => true, () => false);
        await sleep(10_000);
        await sample(match, step);
        return shown;
    }

    async function toStarts(dimension, players) {
        clients.forEach((client, index) => server.send(`execute in ${dimension} run tp ${client.name} ${players[index].start.join(' ')}`));
        await sleep(6000);
    }

    // The middle of the shown path is outdoors more often than the start, so walking away from it is less likely to hit a wall.
    async function reroute(match, dimension) {
        const before = await states();
        if (before.some(state => !state.route)) return;
        const middles = before.map(state => state.route.middle);
        const shown = await guided(match, 'moved along the path', () => clients.forEach((client, index) =>
            server.send(`execute in ${dimension} run tp ${client.name} ${middles[index].join(' ')}`)),
            (state, index) => state.route && state.route.generation !== before[index].route.generation);
        if (!shown) return;

        for (const side of [1, -1]) {
            if ((await states()).some(state => !state.route)) return;
            await reset();
            await all(client => client.ask('walk', { side, ticks: 40 }));
            await sleep(12_000);
            await sample(match, `left the path to the ${side > 0 ? 'right' : 'left'}`);
        }
    }

    const matches = options.starts.split(',').flatMap(start => options.first.split(',').map(first => ({ start: Number(start), first })));
    for (const match of matches) {
        const players = names.map((_, index) => plan.players[(index + match.start) % rosterSize]);
        write(join(work, 'server/baseline/houses.json'), JSON.stringify(Object.fromEntries(players.map(({ house }, index) => [names[index], house]))));
        const lobby = (await states())[0].dimension;
        // The previous match may still be cleaning up.
        let check;
        await until('the lobby to be ready', async () => {
            check = (await server.run('veiled match check', /System chat: (.*)/))[1];
            return /ready/i.test(check);
        }, 60_000, 1000).catch(failure => { throw new Error(check ?? failure.message); });
        await reset();
        await server.persist('veiled match start', /Loading the match map/);
        const loading = performance.now();
        await until('the match world', async () => (await states()).every(state => state.phase && state.dimension !== lobby), 600_000, 200);
        const dimension = (await states())[0].dimension;
        loads.push(performance.now() - loading);
        console.log(`Match loaded in ${Math.round(loads.at(-1))} ms`);

        for (const round of ['cold', 'warm']) {
            await advance('FREE_DAY');
            // The cold sample also covers the downloads since the match started.
            if (round === 'warm') await reset();
            await toStarts(dimension, players);
            await sample(match, `${round} download before guidance`);

            await reset();
            await sleep(10_000);
            await sample(match, `${round} no guidance`);

            if (match.first === 'MEETING') {
                const shown = await guided(match, `${round} MEETING`, () => server.send('veiled match phase skip'));
                if (shown && round === 'cold') await reroute(match, dimension);
                server.send('veiled match phase skip');
            } else {
                // Skipping past the meeting at once leaves RETURN_HOME as the first guidance in the match.
                server.send('veiled match phase skip');
                server.send('veiled match phase skip');
            }
            await phase('MEETING');
            await sleep(6000);
            await guided(match, `${round} RETURN_HOME`, () => server.send('veiled match phase skip'));
        }

        server.send('veiled match stop');
        await until('the lobby', async () => (await states()).every(state => state.dimension === lobby), 120_000, 200);
        await sleep(3000);
    }

    write(join(work, 'results', `${options.label ?? `${options.map}-${clients.length}`}.json`),
        JSON.stringify({ map: options.map, plan, players: clients.length, fps: options.fps, loads, samples }));
    await all(client => client.stop());
    await server.stop();
}

try {
    if (command === 'publish') await publish();
    else if (command === 'run') await run();
    else throw new Error('Usage: navigation-baseline.mjs publish|run [options]');
} finally {
    for (const child of children.reverse()) if (child.exitCode === null) child.kill('SIGTERM');
}
