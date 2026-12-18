import express from 'express';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

export const DOCS_DIR = path.join(__dirname, 'docs');

export function createApp() {
  const app = express();

  app.get('/health', (_req, res) => {
    res.status(200).json({ status: 'ok' });
  });

  app.use(express.static(DOCS_DIR, { extensions: ['html'] }));

  app.get('/', (_req, res) => {
    res.sendFile(path.join(DOCS_DIR, 'index.html'));
  });

  return app;
}

const isMainModule =
  process.argv[1] && path.resolve(process.argv[1]) === __filename;

if (isMainModule) {
  const port = Number(process.env.PORT) || 3000;
  const host = '0.0.0.0';
  const app = createApp();

  app.listen(port, host, () => {
    console.log(`EnforceDoze server listening at http://${host}:${port}`);
  });
}
