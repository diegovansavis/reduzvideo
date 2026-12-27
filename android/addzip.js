// Adiciona entradas STORED ou DEFLATED num APK zip existente, com '/' nos
// nomes (jar/aapt2 no Windows gravam '\', que o Android não resolve).
// Uso: node addzip.js app.apk saida=entipo nozip ...
// Ex.:  node addzip.js app.apk ffmpeg-x64=lib/x86_64/libffmpeg.so
const fs = require('fs');
const zlib = require('zlib');

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c >>> 0;
  }
  return t;
})();
function crc32(buf) {
  let c = 0xFFFFFFFF;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xFF] ^ (c >>> 8);
  return (c ^ 0xFFFFFFFF) >>> 0;
}

const [apk, ...pairs] = process.argv.slice(2);
const data = fs.readFileSync(apk);

// Localiza EOCD
let eocd = -1;
for (let i = data.length - 22; i >= Math.max(0, data.length - 22 - 65536); i--) {
  if (data.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
}
if (eocd < 0) throw new Error('EOCD não achado');
const count = data.readUInt16LE(eocd + 10);
const cdSize = data.readUInt32LE(eocd + 12);
const cdOff = data.readUInt32LE(eocd + 16);
const cdStart = cdOff;
const beforeCd = data.subarray(0, cdStart); // tudo antes do central dir
const oldCd = data.subarray(cdStart, cdStart + cdSize);

const chunks = [beforeCd];
const newCdRecords = [];
let offset = beforeCd.length;

for (const pair of pairs) {
  const eq = pair.indexOf('=');
  const file = pair.slice(0, eq);
  const name = pair.slice(eq + 1);
  const raw = fs.readFileSync(file);
  const comp = zlib.deflateRawSync(raw, { level: 9 });
  const useStore = comp.length >= raw.length;
  const payload = useStore ? raw : comp;
  const method = useStore ? 0 : 8;
  const crc = crc32(raw);
  const nameBuf = Buffer.from(name, 'utf8');

  const lh = Buffer.alloc(30);
  lh.writeUInt32LE(0x04034b50, 0);
  lh.writeUInt16LE(20, 4);            // version needed
  lh.writeUInt16LE(0x0800, 6);        // UTF-8 flag
  lh.writeUInt16LE(method, 8);
  lh.writeUInt16LE(0, 10);            // time
  lh.writeUInt16LE(0, 12);            // date
  lh.writeUInt32LE(crc, 14);
  lh.writeUInt32LE(payload.length, 18);
  lh.writeUInt32LE(raw.length, 22);
  lh.writeUInt16LE(nameBuf.length, 26);
  lh.writeUInt16LE(0, 28);            // extra len
  chunks.push(lh, nameBuf, payload);

  const ch = Buffer.alloc(46);
  ch.writeUInt32LE(0x02014b50, 0);
  ch.writeUInt16LE(20, 4);            // version made by
  ch.writeUInt16LE(20, 6);            // version needed
  ch.writeUInt16LE(0x0800, 8);
  ch.writeUInt16LE(method, 10);
  ch.writeUInt16LE(0, 12);
  ch.writeUInt16LE(0, 14);
  ch.writeUInt32LE(crc, 16);
  ch.writeUInt32LE(payload.length, 20);
  ch.writeUInt32LE(raw.length, 24);
  ch.writeUInt16LE(nameBuf.length, 28);
  ch.writeUInt16LE(0, 30);            // extra
  ch.writeUInt16LE(0, 32);            // comment
  ch.writeUInt16LE(0, 34);            // disk
  ch.writeUInt16LE(0, 36);            // internal attrs
  ch.writeUInt32LE(0, 38);            // external attrs
  ch.writeUInt32LE(offset, 42);       // local header offset
  newCdRecords.push(Buffer.concat([ch, nameBuf]));
  offset += 30 + nameBuf.length + payload.length;
}

const newCd = Buffer.concat([oldCd, ...newCdRecords]);
const eocdBuf = Buffer.alloc(22);
eocdBuf.writeUInt32LE(0x06054b50, 0);
eocdBuf.writeUInt16LE(0, 4);
eocdBuf.writeUInt16LE(0, 6);
eocdBuf.writeUInt16LE(count + pairs.length, 8);
eocdBuf.writeUInt16LE(count + pairs.length, 10);
eocdBuf.writeUInt32LE(newCd.length, 12);
eocdBuf.writeUInt32LE(offset, 16);    // offset do novo central dir

fs.writeFileSync(apk, Buffer.concat([...chunks, newCd, eocdBuf]));
console.log(`OK: ${pairs.length} entradas adicionadas em ${apk}`);
