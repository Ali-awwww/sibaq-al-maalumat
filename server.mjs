// خادم تطوير محلي آمن افتراضياً:
// - يخدم dist/ فقط (ناتج build.mjs)، لا جذر المستودع أبداً،
//   فلا تُقرأ ملفات مثل .git/config أو supabase/*.sql أو .env بطلب مباشر.
// - يربط 127.0.0.1 افتراضياً؛ التجاوز بـ HOST صراحة فقط، والخدمة تبقى dist حتى عندها.
// - يرفض أي مسار يخرج عن dist أو أي مقطع يبدأ بنقطة، بعد فك الترميز والتطبيع.
import { createServer } from 'node:http';
import { readFile, stat, realpath } from 'node:fs/promises';
import { join, normalize, extname, sep } from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildDist } from './build.mjs';

const root = fileURLToPath(new URL('.', import.meta.url));
const distRoot = join(root, 'dist');
const port = Number(process.env.PORT || 3000);
const host = process.env.HOST || '127.0.0.1';
const types = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon'
};

// ابنِ dist عند الإقلاع حتى يعمل `node server.mjs` مباشرة كما في README،
// ودائماً من أحدث ملفات الواجهة.
await buildDist();
const distReal = await realpath(distRoot);

const server = createServer(async (req, res) => {
  try {
    let requestPath;
    try {
      requestPath = decodeURIComponent((req.url || '/').split('?')[0]);
    } catch {
      res.writeHead(400); res.end('Bad Request'); return;
    }
    const requestedFile = requestPath === '/'
      ? 'index.html'
      : requestPath.replace(/^\/+/, '');
    const safePath = normalize(requestedFile);
    const segments = safePath.split(sep);
    const escapes = safePath === '..' || safePath.startsWith(`..${sep}`);
    const hasDotSegment = segments.some((s) => s.startsWith('.') && s !== '.');
    if (escapes || hasDotSegment) {
      res.writeHead(403); res.end('Forbidden'); return;
    }
    let filePath = join(distRoot, safePath);
    let fileStat;
    try {
      fileStat = await stat(filePath);
    } catch {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not Found'); return;
    }
    if (fileStat.isDirectory()) filePath = join(filePath, 'index.html');
    // حماية من الروابط الرمزية: الملف الحقيقي يجب أن يبقى داخل dist.
    const real = await realpath(filePath).catch(() => null);
    if (!real || (real !== distReal && !real.startsWith(distReal + sep))) {
      res.writeHead(403); res.end('Forbidden'); return;
    }
    const body = await readFile(real);
    const contentType = types[extname(real).toLowerCase()] || 'application/octet-stream';
    res.writeHead(200, {
      'Content-Type': contentType,
      'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff'
    });
    res.end(body);
  } catch (error) {
    console.error(error);
    res.writeHead(500, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('Internal Server Error');
  }
});

server.listen(port, host, () => {
  console.log(`سباق المعلومات يستمع على http://${host}:${port} (يخدم dist/ فقط)`);
});
