// 本地开发辅助：把 TCP 127.0.0.1:2377 转发到 Docker Desktop 的引擎命名管道。
// 用途：沙箱文件系统层对 npipe 的 Files.exists() 检查会误判，
// Testcontainers 走 TCP DOCKER_HOST 可绕过该检查。
// 用法：node docker-pipe-relay.js [port=2377] [pipe=dockerDesktopLinuxEngine]
const net = require('net');
const os = osType();
const port = parseInt(process.argv[2] || '2377', 10);
const pipeName = process.argv[3] || 'dockerDesktopLinuxEngine';

function osType() {
    return 'win32';
}

const PIPE = '\\\\.\\pipe\\' + pipeName;

const server = net.createServer((client) => {
    const upstream = net.connect(PIPE);
    client.pipe(upstream).pipe(client);
    const kill = () => { client.destroy(); upstream.destroy(); };
    client.on('error', kill);
    upstream.on('error', kill);
    client.on('close', kill);
    upstream.on('close', kill);
});

server.on('error', (err) => {
    console.error('[relay] listen error: ' + err.message);
    process.exit(1);
});

server.listen(port, '127.0.0.1', () => {
    console.log('[relay] tcp://127.0.0.1:' + port + ' -> ' + PIPE);
});
