import express from 'express';
import cors from 'cors';
import { createAuthMiddleware } from './middleware/auth.js';
import { createAuthRouter } from './routes/auth.js';
import { createRoomsRouter, createUsersAdminRouter } from './routes/rooms.js';
import { createDevicesRouter } from './routes/devices.js';
import { createAiRouter } from './routes/ai.js';
import { createNotificationsRouter } from './routes/notifications.js';
import { createChatRouter } from './routes/chat.js';
import { createRentRouter } from './routes/rent.js';

export function createApp({ db, jwtSecret, wsHub = null, mqttSync = null }) {
  const app = express();

  app.use(cors());
  app.use(express.json({ limit: '10mb' }));

  const authMiddleware = createAuthMiddleware(db, jwtSecret);

  app.get('/api/health', (_req, res) => {
    res.json({ ok: true, service: 'doan20-server', timestamp: Date.now() });
  });

  app.use('/api/auth', createAuthRouter(db, jwtSecret, wsHub, authMiddleware, mqttSync));
  app.use('/api/rooms', createRoomsRouter(db, wsHub, mqttSync, authMiddleware));
  app.use('/api/users', createUsersAdminRouter(db, wsHub, authMiddleware));
  app.use('/api/devices', createDevicesRouter(db, wsHub, authMiddleware));
  app.use('/api/ai', createAiRouter(db, authMiddleware, mqttSync));
  app.use('/api/notifications', createNotificationsRouter(db, wsHub, authMiddleware));
  app.use('/api/chat', createChatRouter(db, wsHub, authMiddleware));
  app.use('/api/rent', createRentRouter(db, wsHub, authMiddleware));

  app.use((err, _req, res, _next) => {
    console.error('[Server Error]', err);
    res.status(err.statusCode || 500).json({
      error: err.message || 'Lỗi máy chủ nội bộ.'
    });
  });

  return app;
}
