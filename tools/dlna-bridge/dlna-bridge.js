#!/usr/bin/env node
/*
 * VibeOn DLNA Bridge — a tiny, zero-dependency UPnP/DLNA MediaServer.
 *
 * Purpose: make a folder of videos discoverable by the VibeOn app (and any DLNA
 * client). The app discovers servers via SSDP M-SEARCH, reads a device-
 * description XML, then issues a ContentDirectory SOAP `Browse` and streams the
 * `res` URLs over HTTP. This script implements exactly that handshake.
 *
 * Run it on the machine that holds the media (this laptop):
 *     node dlna-bridge.js "D:\\path\\to\\your\\videos"
 *
 * Optional env overrides:
 *     PORT=8200          HTTP port for description/control/streaming
 *     HOST_IP=10.0.0.42  LAN IP to advertise (auto-detected if unset)
 *     NAME="My Laptop"   friendlyName shown in the app
 *
 * Only Node's built-in modules are used (http, dgram, fs, path, os, crypto).
 */

'use strict';

const http = require('http');
const dgram = require('dgram');
const fs = require('fs');
const path = require('path');
const os = require('os');
const crypto = require('crypto');

// ---- Config ---------------------------------------------------------------

const MEDIA_DIR = path.resolve(process.argv[2] || process.cwd());
const PORT = parseInt(process.env.PORT || '8200', 10);
const FRIENDLY_NAME = process.env.NAME || `VibeOn Bridge (${os.hostname()})`;
const HOST_IP = process.env.HOST_IP || pickLanIp();
const UDN = 'uuid:' + stableUuid(MEDIA_DIR + '|' + HOST_IP + '|' + PORT);
const SSDP_ADDR = '239.255.255.250';
const SSDP_PORT = 1900;
const DEVICE_TYPE = 'urn:schemas-upnp-org:device:MediaServer:1';
const CD_TYPE = 'urn:schemas-upnp-org:service:ContentDirectory:1';

if (!fs.existsSync(MEDIA_DIR) || !fs.statSync(MEDIA_DIR).isDirectory()) {
  console.error(`Media directory not found: ${MEDIA_DIR}`);
  console.error(`Usage: node dlna-bridge.js "<folder-with-videos>"`);
  process.exit(1);
}

const VIDEO_EXT = new Set([
  '.mp4', '.mkv', '.avi', '.mov', '.m4v', '.webm', '.flv', '.wmv',
  '.mpg', '.mpeg', '.ts', '.m2ts', '.3gp', '.ogv', '.mts',
]);
const MIME = {
  '.mp4': 'video/mp4', '.m4v': 'video/mp4', '.mkv': 'video/x-matroska',
  '.avi': 'video/x-msvideo', '.mov': 'video/quicktime', '.webm': 'video/webm',
  '.flv': 'video/x-flv', '.wmv': 'video/x-ms-wmv', '.mpg': 'video/mpeg',
  '.mpeg': 'video/mpeg', '.ts': 'video/mp2t', '.m2ts': 'video/mp2t',
  '.mts': 'video/mp2t', '.3gp': 'video/3gpp', '.ogv': 'video/ogg',
};

// ---- Object IDs <-> relative paths ----------------------------------------
// ObjectID "0" is the root. Other IDs are the base64url of the relative POSIX
// path, so they round-trip safely through XML and back into a filesystem path.

const idForPath = (rel) => (rel === '' ? '0' : Buffer.from(rel, 'utf8').toString('base64url'));
const pathForId = (id) => (id === '0' || !id ? '' : Buffer.from(id, 'base64url').toString('utf8'));

function resolveWithin(rel) {
  const abs = path.resolve(MEDIA_DIR, rel);
  const root = path.resolve(MEDIA_DIR);
  if (abs !== root && !abs.startsWith(root + path.sep)) return null; // path traversal guard
  return abs;
}

// ---- HTTP server: description, SCPD, control (Browse), media streaming -----

const server = http.createServer((req, res) => {
  const url = new URL(req.url, `http://${HOST_IP}:${PORT}`);
  const pathname = decodeURIComponent(url.pathname);

  try {
    if (pathname === '/description.xml') return sendXml(res, deviceDescription());
    if (pathname === '/scpd/ContentDir.xml') return sendXml(res, contentDirectoryScpd());
    if (pathname === '/ctl/ContentDir' && req.method === 'POST') return handleControl(req, res);
    if (pathname.startsWith('/media/')) return streamMedia(req, res, pathname.slice('/media/'.length));
    res.writeHead(404).end('Not found');
  } catch (e) {
    console.error('Request error:', e);
    if (!res.headersSent) res.writeHead(500).end('Server error');
  }
});

function sendXml(res, xml) {
  const body = Buffer.from(xml, 'utf8');
  res.writeHead(200, { 'Content-Type': 'text/xml; charset="utf-8"', 'Content-Length': body.length });
  res.end(body);
}

function handleControl(req, res) {
  let raw = '';
  req.on('data', (c) => (raw += c));
  req.on('end', () => {
    const objectId = (raw.match(/<ObjectID>([\s\S]*?)<\/ObjectID>/) || [, '0'])[1].trim();
    const didl = buildDidl(objectId);
    const soap =
      '<?xml version="1.0" encoding="utf-8"?>' +
      '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" ' +
      's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>' +
      `<u:BrowseResponse xmlns:u="${CD_TYPE}">` +
      `<Result>${xmlEscape(didl.xml)}</Result>` +
      `<NumberReturned>${didl.count}</NumberReturned>` +
      `<TotalMatches>${didl.count}</TotalMatches>` +
      '<UpdateID>1</UpdateID>' +
      '</u:BrowseResponse></s:Body></s:Envelope>';
    sendXml(res, soap);
  });
}

// Builds DIDL-Lite for the direct children of `objectId` (folders + video items).
function buildDidl(objectId) {
  const rel = pathForId(objectId);
  const abs = resolveWithin(rel);
  let entries = [];
  if (abs) {
    try {
      entries = fs.readdirSync(abs, { withFileTypes: true });
    } catch { /* unreadable dir → empty */ }
  }

  const folders = entries.filter((e) => e.isDirectory()).sort(byName);
  const files = entries
    .filter((e) => e.isFile() && VIDEO_EXT.has(path.extname(e.name).toLowerCase()))
    .sort(byName);

  let xml =
    '<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" ' +
    'xmlns:dc="http://purl.org/dc/elements/1.1/" ' +
    'xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/">';

  for (const f of folders) {
    const childRel = rel ? `${rel}/${f.name}` : f.name;
    xml +=
      `<container id="${xmlEscape(idForPath(childRel))}" parentID="${xmlEscape(objectId)}" restricted="1">` +
      `<dc:title>${xmlEscape(f.name)}</dc:title>` +
      '<upnp:class>object.container.storageFolder</upnp:class></container>';
  }

  for (const f of files) {
    const childRel = rel ? `${rel}/${f.name}` : f.name;
    const mime = MIME[path.extname(f.name).toLowerCase()] || 'video/mp4';
    const streamUrl =
      `http://${HOST_IP}:${PORT}/media/${encodeURIComponent(idForPath(childRel))}`;
    xml +=
      `<item id="${xmlEscape(idForPath(childRel))}" parentID="${xmlEscape(objectId)}" restricted="1">` +
      `<dc:title>${xmlEscape(stripExt(f.name))}</dc:title>` +
      '<upnp:class>object.item.videoItem</upnp:class>' +
      `<res protocolInfo="http-get:*:${mime}:DLNA.ORG_OP=01;DLNA.ORG_FLAGS=01700000000000000000000000000000">` +
      `${xmlEscape(streamUrl)}</res></item>`;
  }

  xml += '</DIDL-Lite>';
  return { xml, count: folders.length + files.length };
}

// Streams a media file with HTTP Range support (required for ExoPlayer seeking).
function streamMedia(req, res, idSegment) {
  const rel = pathForId(decodeURIComponent(idSegment));
  const abs = resolveWithin(rel);
  if (!abs || !fs.existsSync(abs) || !fs.statSync(abs).isFile()) {
    return res.writeHead(404).end('Not found');
  }
  const size = fs.statSync(abs).size;
  const type = MIME[path.extname(abs).toLowerCase()] || 'application/octet-stream';
  const range = req.headers.range;

  const headBase = { 'Content-Type': type, 'Accept-Ranges': 'bytes' };

  if (range) {
    const m = /bytes=(\d*)-(\d*)/.exec(range);
    let start = m && m[1] ? parseInt(m[1], 10) : 0;
    let end = m && m[2] ? parseInt(m[2], 10) : size - 1;
    if (isNaN(start) || isNaN(end) || start > end || end >= size) {
      return res.writeHead(416, { 'Content-Range': `bytes */${size}` }).end();
    }
    res.writeHead(206, {
      ...headBase,
      'Content-Range': `bytes ${start}-${end}/${size}`,
      'Content-Length': end - start + 1,
    });
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(abs, { start, end }).pipe(res);
  } else {
    res.writeHead(200, { ...headBase, 'Content-Length': size });
    if (req.method === 'HEAD') return res.end();
    fs.createReadStream(abs).pipe(res);
  }
}

// ---- SSDP responder + announcements ---------------------------------------

const ssdp = dgram.createSocket({ type: 'udp4', reuseAddr: true });

ssdp.on('message', (msg, rinfo) => {
  const text = msg.toString();
  if (!text.startsWith('M-SEARCH')) return;
  const st = (text.match(/^ST:[ \t]*(.+)$/im) || [, ''])[1].trim();
  const wanted = ['ssdp:all', 'upnp:rootdevice', DEVICE_TYPE, CD_TYPE];
  if (!wanted.includes(st)) return;

  // Echo the searched ST (or our device type for ssdp:all) back via unicast.
  const replyST = st === 'ssdp:all' ? DEVICE_TYPE : st;
  const reply = ssdpHeaders('HTTP/1.1 200 OK', replyST);
  ssdp.send(Buffer.from(reply), rinfo.port, rinfo.address);
});

function ssdpHeaders(statusLine, st) {
  return (
    `${statusLine}\r\n` +
    'CACHE-CONTROL: max-age=1800\r\n' +
    `DATE: ${new Date().toUTCString()}\r\n` +
    'EXT:\r\n' +
    `LOCATION: http://${HOST_IP}:${PORT}/description.xml\r\n` +
    `SERVER: ${os.type()}/${os.release()} UPnP/1.0 VibeOnBridge/1.0\r\n` +
    `ST: ${st}\r\n` +
    `USN: ${UDN}::${st}\r\n` +
    '\r\n'
  );
}

// Multicast NOTIFY ssdp:alive so clients that listen passively also find us.
function announce(nts = 'ssdp:alive') {
  for (const st of [DEVICE_TYPE, CD_TYPE, 'upnp:rootdevice']) {
    const m =
      'NOTIFY * HTTP/1.1\r\n' +
      `HOST: ${SSDP_ADDR}:${SSDP_PORT}\r\n` +
      'CACHE-CONTROL: max-age=1800\r\n' +
      `LOCATION: http://${HOST_IP}:${PORT}/description.xml\r\n` +
      `NT: ${st}\r\n` +
      `NTS: ${nts}\r\n` +
      `SERVER: ${os.type()}/${os.release()} UPnP/1.0 VibeOnBridge/1.0\r\n` +
      `USN: ${UDN}::${st}\r\n` +
      '\r\n';
    ssdp.send(Buffer.from(m), SSDP_PORT, SSDP_ADDR);
  }
}

// ---- XML documents --------------------------------------------------------

function deviceDescription() {
  return (
    '<?xml version="1.0" encoding="utf-8"?>' +
    '<root xmlns="urn:schemas-upnp-org:device-1-0">' +
    '<specVersion><major>1</major><minor>0</minor></specVersion>' +
    '<device>' +
    `<deviceType>${DEVICE_TYPE}</deviceType>` +
    `<friendlyName>${xmlEscape(FRIENDLY_NAME)}</friendlyName>` +
    '<manufacturer>VibeOn</manufacturer>' +
    '<modelName>VibeOn DLNA Bridge</modelName>' +
    `<UDN>${UDN}</UDN>` +
    '<serviceList><service>' +
    `<serviceType>${CD_TYPE}</serviceType>` +
    '<serviceId>urn:upnp-org:serviceId:ContentDirectory</serviceId>' +
    '<controlURL>/ctl/ContentDir</controlURL>' +
    '<eventSubURL>/evt/ContentDir</eventSubURL>' +
    '<SCPDURL>/scpd/ContentDir.xml</SCPDURL>' +
    '</service></serviceList>' +
    '</device></root>'
  );
}

function contentDirectoryScpd() {
  // Minimal SCPD advertising the Browse action; enough for standards-y clients.
  return (
    '<?xml version="1.0" encoding="utf-8"?>' +
    '<scpd xmlns="urn:schemas-upnp-org:service-1-0">' +
    '<specVersion><major>1</major><minor>0</minor></specVersion>' +
    '<actionList><action><name>Browse</name><argumentList>' +
    '<argument><name>ObjectID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ObjectID</relatedStateVariable></argument>' +
    '<argument><name>Result</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Result</relatedStateVariable></argument>' +
    '</argumentList></action></actionList>' +
    '<serviceStateTable>' +
    '<stateVariable sendEvents="no"><name>A_ARG_TYPE_ObjectID</name><dataType>string</dataType></stateVariable>' +
    '<stateVariable sendEvents="no"><name>A_ARG_TYPE_Result</name><dataType>string</dataType></stateVariable>' +
    '</serviceStateTable></scpd>'
  );
}

// ---- Helpers --------------------------------------------------------------

function xmlEscape(s) {
  return String(s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&apos;');
}
const byName = (a, b) => a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' });
const stripExt = (name) => name.replace(/\.[^.]+$/, '');

function pickLanIp() {
  const ifaces = os.networkInterfaces();
  let candidate = null;
  for (const list of Object.values(ifaces)) {
    for (const ni of list || []) {
      if (ni.family !== 'IPv4' || ni.internal) continue;
      if (/^192\.168\.|^10\.|^172\.(1[6-9]|2\d|3[01])\./.test(ni.address)) return ni.address;
      candidate = candidate || ni.address;
    }
  }
  return candidate || '127.0.0.1';
}

function stableUuid(seed) {
  const h = crypto.createHash('sha1').update(seed).digest('hex');
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20, 32)}`;
}

// ---- Boot -----------------------------------------------------------------

server.listen(PORT, '0.0.0.0', () => {
  console.log(`HTTP   : http://${HOST_IP}:${PORT}/description.xml`);
});

ssdp.bind(SSDP_PORT, () => {
  try {
    ssdp.addMembership(SSDP_ADDR);
  } catch (e) {
    console.warn('Multicast join failed (M-SEARCH replies still work):', e.message);
  }
  console.log(`SSDP   : listening on ${SSDP_ADDR}:${SSDP_PORT}`);
  console.log(`Serving: ${MEDIA_DIR}`);
  console.log(`Name   : ${FRIENDLY_NAME}`);
  console.log('Ready. Open the app → Browse → Local Network → Scan.');
  // Announce a few times on startup; UDP is lossy.
  announce();
  setTimeout(announce, 500);
  setTimeout(announce, 1500);
  setInterval(announce, 30000);
});

function shutdown() {
  try { announce('ssdp:byebye'); } catch {}
  setTimeout(() => process.exit(0), 200);
}
process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
