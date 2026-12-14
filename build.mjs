import { cp, mkdir } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { join } from 'node:path';

const root = fileURLToPath(new URL('.', import.meta.url));

// بناء نسخة dist/ الثابتة للعبة — تنسخ كل ملفات الواجهة اللازمة للتشغيل.
// هذه القائمة هي مصدر الحقيقة الوحيد لما يُخدم/يُحزم؛ server.mjs يستوردها.
export async function buildDist() {
  await mkdir(join(root, 'dist'), { recursive: true });
  await Promise.all([
    cp(join(root, 'index.html'), join(root, 'dist/index.html')),
    cp(join(root, 'styles.css'), join(root, 'dist/styles.css')),
    cp(join(root, 'features.css'), join(root, 'dist/features.css')),
    cp(join(root, 'app.js'), join(root, 'dist/app.js')),
    cp(join(root, 'questions.js'), join(root, 'dist/questions.js')),
    cp(join(root, 'config.js'), join(root, 'dist/config.js')),
    cp(join(root, 'update-check.js'), join(root, 'dist/update-check.js')),
  ]);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  await buildDist();
  console.log('Static build ready in dist/');
}
