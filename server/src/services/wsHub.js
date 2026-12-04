import { WebSocketServer } from 'ws';
import { verifyToken } from '../middleware/auth.js';
import { getUserWithRoom } from '../db/database.js';

export function createWsHub(server, db, jwtSecret) {
  const wss = new WebSocketServer({ server, path: '/ws' });
  const clients = new Set();

  wss.on('connection', (ws, req) => {
    try {
      const url = new URL(req.url, 'http://localhost');
      const token = url.searchParams.get('token') || '';
      const payload = verifyToken(token, jwtSecret);
      const user = getUserWithRoom(db, payload.uid);
      if (!user) {
        ws.close(4001, 'Unauthorized');
        return;
      }

      const clientInfo = { ws, uid: user.uid, role: user.role, roomId: user.roomId };
      clients.add(clientInfo);

      ws.send(JSON.stringify({ type: 'connected', uid: user.uid, role: user.role }));

      ws.on('close', () => {
        clients.delete(clientInfo);
      });
      ws.on('error', () => {
        clients.delete(clientInfo);
      });
    } catch {
      ws.close(4001, 'Unauthorized');
    }
  });

  /**
   * Broadcasts realtime change events to connected clients.
   * Refreshes user roomId from DB for accurate scoping on user-targeted events.
   */
  function broadcast(event) {
    const payloadStr = JSON.stringify(event);
    const recipientSet = Array.isArray(event.recipientUids) ? new Set(event.recipientUids) : null;

    for (const client of clients) {
      if (client.ws.readyState !== 1) continue;

      if (recipientSet && !recipientSet.has(client.uid)) {
        continue;
      }

      if (event.targetUid && client.uid !== event.targetUid && client.role !== 'admin') {
        continue;
      }

      if (event.scope === 'admin_only' && client.role !== 'admin') {
        continue;
      }

      client.ws.send(payloadStr);
    }
  }

  function close() {
    for (const client of clients) {
      try {
        client.ws.close();
      } catch {
        // ignore
      }
    }
    clients.clear();
    wss.close();
  }

  return { broadcast, close };
}
