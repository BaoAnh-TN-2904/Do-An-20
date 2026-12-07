import http from 'node:http';
import { getServerConfig } from './config/env.js';
import { createDatabase } from './db/database.js';
import { createApp } from './app.js';
import { createWsHub } from './services/wsHub.js';
import { createMqttSyncService } from './services/mqttSync.js';
import { startReminderScheduler } from './services/reminderScheduler.js';

const config = getServerConfig();
const db = createDatabase(config.dbPath, config.seed);

const server = http.createServer();
const wsHub = createWsHub(server, db, config.jwtSecret);
const mqttSync = createMqttSyncService(db, config.mqtt, wsHub);
let reminderScheduler = null;
const app = createApp({
  db,
  jwtSecret: config.jwtSecret,
  wsHub,
  mqttSync
});

server.on('request', app);

server.listen(config.port, '0.0.0.0', () => {
  console.log(`[DoAn20 Server] Running at http://0.0.0.0:${config.port}`);
  console.log(`[DoAn20 Server] SQLite DB: ${config.dbPath}`);
  mqttSync.start();
  reminderScheduler = startReminderScheduler(db, wsHub);
});

function shutdown() {
  console.log('[DoAn20 Server] Shutting down...');
  reminderScheduler?.stop();
  mqttSync.stop();
  wsHub.close();
  server.close(() => {
    db.close();
    process.exit(0);
  });
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
