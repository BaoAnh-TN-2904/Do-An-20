import crypto from 'node:crypto';
import express from 'express';

const MAX_MESSAGE_TEXT_LEN = 2000;
const MAX_IMAGE_BASE64_LEN = 3_500_000;

export function buildDirectConversationId(uidA, uidB) {
  const [first, second] = [String(uidA), String(uidB)].sort();
  return `direct:${first}:${second}`;
}

export function buildRoomConversationId(roomId) {
  return `room:${String(roomId)}`;
}

function ensureRoomConversationRow(db, roomId) {
  if (!roomId) return null;
  const id = buildRoomConversationId(roomId);
  const existing = db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(id);
  if (existing) return existing;

  const room = db.prepare('SELECT id, createdAt FROM rooms WHERE id = ?').get(roomId);
  if (!room) return null;

  const now = Date.now();
  db.prepare(`
    INSERT OR IGNORE INTO chat_conversations (id, type, roomId, userA, userB, lastMessageText, lastMessageAt, createdAt)
    VALUES (?, 'room', ?, '', '', '', 0, ?)
  `).run(id, roomId, Number(room.createdAt || now));
  return db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(id);
}

function ensureAccessibleRoomConversations(db, user) {
  if (user.role === 'admin') {
    const rooms = db.prepare('SELECT id FROM rooms').all();
    for (const r of rooms) {
      ensureRoomConversationRow(db, r.id);
    }
  } else if (user.roomId) {
    ensureRoomConversationRow(db, user.roomId);
  }
}

function canAccessConversation(db, conv, user) {
  if (!conv || !user) return false;
  if (conv.type === 'direct') {
    return conv.userA === user.uid || conv.userB === user.uid;
  }
  if (conv.type === 'room') {
    const roomExists = db.prepare('SELECT id FROM rooms WHERE id = ?').get(conv.roomId);
    if (!roomExists) return false;
    if (user.role === 'admin') return true;
    return Boolean(user.roomId) && conv.roomId === user.roomId;
  }
  return false;
}

function getConversationRecipientUids(db, conv) {
  if (!conv) return [];
  if (conv.type === 'direct') {
    return [conv.userA, conv.userB].filter(Boolean);
  }
  if (conv.type === 'room') {
    const admins = db.prepare("SELECT uid FROM users WHERE role = 'admin'").all().map((r) => r.uid);
    const residents = db
      .prepare("SELECT uid FROM users WHERE role = 'user' AND roomId = ?")
      .all(conv.roomId)
      .map((r) => r.uid);
    return Array.from(new Set([...admins, ...residents]));
  }
  return [];
}

function getUnreadCountForConversation(db, convId, userUid) {
  const readRow = db
    .prepare('SELECT lastReadAt FROM chat_reads WHERE conversationId = ? AND userUid = ?')
    .get(convId, userUid);
  const lastReadAt = Number(readRow?.lastReadAt || 0);
  const countRow = db
    .prepare(`
      SELECT COUNT(*) AS cnt
      FROM chat_messages
      WHERE conversationId = ?
        AND createdAt > ?
        AND senderUid != ?
        AND isDeleted = 0
    `)
    .get(convId, lastReadAt, userUid);
  return Number(countRow?.cnt || 0);
}

function formatConversationForUser(db, conv, user) {
  const unreadCount = getUnreadCountForConversation(db, conv.id, user.uid);

  if (conv.type === 'room') {
    const room = db.prepare('SELECT id, roomName, roomCode, floor FROM rooms WHERE id = ?').get(conv.roomId);
    const memberCountRow = db
      .prepare("SELECT COUNT(*) AS cnt FROM users WHERE role = 'user' AND roomId = ?")
      .get(conv.roomId);
    const memberCount = Number(memberCountRow?.cnt || 0);
    const roomTitle = room?.roomName ? `Nhóm ${room.roomName}` : `Nhóm ${conv.roomId}`;
    const floorPart = room?.floor ? `${room.floor} · ` : '';

    return {
      id: conv.id,
      type: 'room',
      title: roomTitle,
      subtitle: `${floorPart}${memberCount} cư dân & Chủ nhà`,
      roomId: conv.roomId,
      peerUid: '',
      peerRole: '',
      memberCount,
      lastMessageText: conv.lastMessageText || '',
      lastMessageAt: Number(conv.lastMessageAt || 0),
      unreadCount,
      createdAt: Number(conv.createdAt || 0)
    };
  }

  const peerUid = conv.userA === user.uid ? conv.userB : conv.userA;
  const peer = db
    .prepare(`
      SELECT u.uid, u.fullName, u.role, u.roomId, r.roomName AS roomName
      FROM users u
      LEFT JOIN rooms r ON u.roomId = r.id
      WHERE u.uid = ?
    `)
    .get(peerUid);

  const peerName = peer?.fullName || 'Người dùng';
  const peerRole = peer?.role === 'admin' ? 'admin' : 'user';
  const subtitle =
    peerRole === 'admin'
      ? 'Chủ nhà'
      : peer?.roomName
        ? peer.roomName
        : 'Chưa xếp phòng';

  return {
    id: conv.id,
    type: 'direct',
    title: peerName,
    subtitle,
    roomId: peer?.roomId || '',
    peerUid,
    peerRole,
    memberCount: 2,
    lastMessageText: conv.lastMessageText || '',
    lastMessageAt: Number(conv.lastMessageAt || 0),
    unreadCount,
    createdAt: Number(conv.createdAt || 0)
  };
}

function mapMessageRow(row, convType, viewer) {
  const isDeleted = Boolean(row.isDeleted);
  const canDelete =
    !isDeleted &&
    (row.senderUid === viewer.uid || (viewer.role === 'admin' && convType === 'room'));

  return {
    id: row.id,
    conversationId: row.conversationId,
    senderUid: row.senderUid,
    senderName: row.senderName || (row.senderRole === 'admin' ? 'Chủ nhà' : 'Người thuê'),
    senderRole: row.senderRole === 'admin' ? 'admin' : 'user',
    text: isDeleted ? '' : row.text || '',
    imageBase64: isDeleted ? '' : row.imageBase64 || '',
    isDeleted,
    deletedByUid: row.deletedByUid || '',
    canDelete,
    createdAt: Number(row.createdAt || 0)
  };
}

function getAccessibleConversations(db, user) {
  ensureAccessibleRoomConversations(db, user);

  const directRows = db
    .prepare("SELECT * FROM chat_conversations WHERE type = 'direct' AND (userA = ? OR userB = ?)")
    .all(user.uid, user.uid);

  let roomRows = [];
  if (user.role === 'admin') {
    roomRows = db
      .prepare(`
        SELECT c.*
        FROM chat_conversations c
        INNER JOIN rooms r ON c.roomId = r.id
        WHERE c.type = 'room'
      `)
      .all();
  } else if (user.roomId) {
    roomRows = db
      .prepare(`
        SELECT c.*
        FROM chat_conversations c
        INNER JOIN rooms r ON c.roomId = r.id
        WHERE c.type = 'room' AND c.roomId = ?
      `)
      .all(user.roomId);
  }

  return [...roomRows, ...directRows]
    .map((conv) => formatConversationForUser(db, conv, user))
    .sort((a, b) => {
      if (a.lastMessageAt !== b.lastMessageAt) return b.lastMessageAt - a.lastMessageAt;
      if (a.type !== b.type) return a.type === 'room' ? -1 : 1;
      return a.title.localeCompare(b.title, 'vi');
    });
}

function countUnreadNotificationsForUser(db, user) {
  if (user.role === 'admin') return 0;
  const roomId = user.roomId || '';
  const row = db
    .prepare(`
      SELECT COUNT(*) AS cnt
      FROM notifications n
      LEFT JOIN notification_reads nr
        ON nr.notificationId = n.id AND nr.userUid = ?
      WHERE nr.readAt IS NULL
        AND (
          n.targetScope = 'all'
          OR (n.targetScope = 'room' AND ? != '' AND n.targetRoomId = ?)
          OR (n.targetScope = 'user' AND n.targetUserId = ?)
        )
    `)
    .get(user.uid, roomId, roomId, user.uid);
  return Number(row?.cnt || 0);
}

function markConversationRead(db, convId, userUid, timestamp = Date.now()) {
  db.prepare(`
    INSERT INTO chat_reads (conversationId, userUid, lastReadAt)
    VALUES (?, ?, ?)
    ON CONFLICT(conversationId, userUid) DO UPDATE SET lastReadAt = MAX(lastReadAt, excluded.lastReadAt)
  `).run(convId, userUid, timestamp);
}

function refreshConversationLastMessage(db, convId) {
  const latest = db
    .prepare(`
      SELECT text, imageBase64, isDeleted, createdAt
      FROM chat_messages
      WHERE conversationId = ?
      ORDER BY createdAt DESC
      LIMIT 1
    `)
    .get(convId);

  if (!latest) {
    db.prepare('UPDATE chat_conversations SET lastMessageText = ?, lastMessageAt = 0 WHERE id = ?').run('', convId);
    return;
  }

  const preview = latest.isDeleted
    ? 'Tin nhắn đã bị thu hồi'
    : latest.text?.trim()
      ? latest.text.trim().slice(0, 120)
      : latest.imageBase64
        ? '[Hình ảnh]'
        : '';

  db.prepare('UPDATE chat_conversations SET lastMessageText = ?, lastMessageAt = ? WHERE id = ?').run(
    preview,
    Number(latest.createdAt || 0),
    convId
  );
}

export function createChatRouter(db, wsHub, { requireAuth }) {
  const router = express.Router();
  router.use(requireAuth);

  // GET /api/chat/unread-summary
  router.get('/unread-summary', (req, res) => {
    const conversations = getAccessibleConversations(db, req.user);
    const unreadMessages = conversations.reduce((sum, c) => sum + Number(c.unreadCount || 0), 0);
    const unreadNotifications = countUnreadNotificationsForUser(db, req.user);
    return res.json({
      unreadMessages,
      unreadNotifications,
      totalUnread: unreadMessages + unreadNotifications
    });
  });

  // GET /api/chat/contacts — Contacts visible for starting 1-1 direct chats (privacy-safe: no email/phone)
  router.get('/contacts', (req, res) => {
    const rows = db
      .prepare(`
        SELECT u.uid, u.fullName, u.role, u.roomId, r.roomName AS roomName
        FROM users u
        LEFT JOIN rooms r ON u.roomId = r.id
        WHERE u.uid != ?
        ORDER BY CASE WHEN u.role = 'admin' THEN 0 ELSE 1 END, r.roomName ASC, u.fullName ASC
      `)
      .all(req.user.uid);

    const contacts = rows.map((r) => ({
      uid: r.uid,
      fullName: r.fullName,
      role: r.role === 'admin' ? 'admin' : 'user',
      roomId: r.roomId || '',
      roomName: r.role === 'admin' ? 'Chủ nhà' : r.roomName || 'Chưa xếp phòng'
    }));

    return res.json({ contacts });
  });

  // GET /api/chat/conversations
  router.get('/conversations', (req, res) => {
    const conversations = getAccessibleConversations(db, req.user);
    const totalUnreadMessages = conversations.reduce((sum, c) => sum + Number(c.unreadCount || 0), 0);
    return res.json({ conversations, totalUnreadMessages });
  });

  // POST /api/chat/conversations/direct — Get or create a 1-1 conversation with peerUid
  router.post('/conversations/direct', (req, res) => {
    const peerUid = String(req.body?.peerUid ?? '').trim();
    if (!peerUid) {
      return res.status(400).json({ error: 'Vui lòng chọn người nhận.' });
    }
    if (peerUid === req.user.uid) {
      return res.status(400).json({ error: 'Không thể tự tạo cuộc trò chuyện với chính mình.' });
    }

    const peer = db.prepare('SELECT uid FROM users WHERE uid = ?').get(peerUid);
    if (!peer) {
      return res.status(404).json({ error: 'Người dùng không tồn tại.' });
    }

    const convId = buildDirectConversationId(req.user.uid, peerUid);
    const [userA, userB] = [req.user.uid, peerUid].sort();
    const now = Date.now();

    db.prepare(`
      INSERT OR IGNORE INTO chat_conversations (id, type, roomId, userA, userB, lastMessageText, lastMessageAt, createdAt)
      VALUES (?, 'direct', '', ?, ?, '', 0, ?)
    `).run(convId, userA, userB, now);

    const conv = db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(convId);
    return res.status(200).json({
      conversation: formatConversationForUser(db, conv, req.user)
    });
  });

  // GET /api/chat/conversations/:id/messages
  router.get('/conversations/:id/messages', (req, res) => {
    const convId = String(req.params.id || '').trim();
    if (convId.startsWith('room:')) {
      ensureRoomConversationRow(db, convId.slice(5));
    }

    const conv = db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(convId);
    if (!conv) {
      return res.status(404).json({ error: 'Cuộc trò chuyện không tồn tại.' });
    }
    if (!canAccessConversation(db, conv, req.user)) {
      return res.status(403).json({ error: 'Bạn không có quyền truy cập cuộc trò chuyện này.' });
    }

    const limit = Math.min(Math.max(Number(req.query.limit || 80), 1), 200);
    const rows = db
      .prepare(`
        SELECT *
        FROM chat_messages
        WHERE conversationId = ?
        ORDER BY createdAt DESC
        LIMIT ?
      `)
      .all(convId, limit)
      .reverse();

    markConversationRead(db, convId, req.user.uid, Date.now());

    return res.json({
      conversation: formatConversationForUser(db, conv, req.user),
      messages: rows.map((r) => mapMessageRow(r, conv.type, req.user))
    });
  });

  // POST /api/chat/conversations/:id/messages
  router.post('/conversations/:id/messages', (req, res) => {
    const convId = String(req.params.id || '').trim();
    if (convId.startsWith('room:')) {
      ensureRoomConversationRow(db, convId.slice(5));
    }

    const conv = db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(convId);
    if (!conv) {
      return res.status(404).json({ error: 'Cuộc trò chuyện không tồn tại.' });
    }
    if (!canAccessConversation(db, conv, req.user)) {
      return res.status(403).json({ error: 'Bạn không có quyền gửi tin nhắn trong cuộc trò chuyện này.' });
    }

    const text = String(req.body?.text ?? '').trim().slice(0, MAX_MESSAGE_TEXT_LEN);
    const imageBase64 = String(req.body?.imageBase64 ?? '').trim();

    if (!text && !imageBase64) {
      return res.status(400).json({ error: 'Vui lòng nhập nội dung hoặc chọn ảnh.' });
    }
    if (imageBase64.length > MAX_IMAGE_BASE64_LEN) {
      return res.status(400).json({ error: 'Ảnh đính kèm quá lớn (tối đa ~2.5MB).' });
    }

    const id = 'msg-' + crypto.randomUUID().slice(0, 12);
    const createdAt = Date.now();
    const senderName = req.user.fullName || (req.user.role === 'admin' ? 'Chủ nhà' : 'Người thuê');
    const preview = text ? text.slice(0, 120) : '[Hình ảnh]';

    db.prepare(`
      INSERT INTO chat_messages (
        id, conversationId, senderUid, senderName, senderRole, text, imageBase64, isDeleted, deletedByUid, createdAt
      ) VALUES (?, ?, ?, ?, ?, ?, ?, 0, '', ?)
    `).run(id, convId, req.user.uid, senderName, req.user.role, text, imageBase64, createdAt);

    db.prepare('UPDATE chat_conversations SET lastMessageText = ?, lastMessageAt = ? WHERE id = ?').run(
      preview,
      createdAt,
      convId
    );
    markConversationRead(db, convId, req.user.uid, createdAt);

    const row = db.prepare('SELECT * FROM chat_messages WHERE id = ?').get(id);
    const messagePayload = mapMessageRow(row, conv.type, req.user);
    const recipientUids = getConversationRecipientUids(db, conv);

    wsHub?.broadcast({
      type: 'chat_message',
      conversationId: convId,
      message: {
        ...messagePayload,
        canDelete: false
      },
      recipientUids
    });

    return res.status(201).json({ message: messagePayload });
  });

  // POST /api/chat/conversations/:id/read
  router.post('/conversations/:id/read', (req, res) => {
    const convId = String(req.params.id || '').trim();
    const conv = db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(convId);
    if (!conv || !canAccessConversation(db, conv, req.user)) {
      return res.status(403).json({ error: 'Không có quyền truy cập cuộc trò chuyện này.' });
    }
    markConversationRead(db, convId, req.user.uid, Date.now());
    wsHub?.broadcast({
      type: 'chat_unread_changed',
      conversationId: convId,
      recipientUids: [req.user.uid]
    });
    return res.json({ ok: true });
  });

  // DELETE /api/chat/messages/:messageId — Recall own message or admin deletes in room group
  router.delete('/messages/:messageId', (req, res) => {
    const messageId = String(req.params.messageId || '').trim();
    const msg = db.prepare('SELECT * FROM chat_messages WHERE id = ?').get(messageId);
    if (!msg) {
      return res.status(404).json({ error: 'Không tìm thấy tin nhắn.' });
    }

    const conv = db.prepare('SELECT * FROM chat_conversations WHERE id = ?').get(msg.conversationId);
    if (!conv || !canAccessConversation(db, conv, req.user)) {
      return res.status(403).json({ error: 'Bạn không có quyền thao tác với tin nhắn này.' });
    }

    const isOwner = msg.senderUid === req.user.uid;
    const isAdminInRoomGroup = req.user.role === 'admin' && conv.type === 'room';
    if (!isOwner && !isAdminInRoomGroup) {
      return res.status(403).json({ error: 'Bạn chỉ có thể thu hồi tin nhắn của chính mình.' });
    }

    if (!msg.isDeleted) {
      db.prepare(`
        UPDATE chat_messages
        SET isDeleted = 1, text = '', imageBase64 = '', deletedByUid = ?
        WHERE id = ?
      `).run(req.user.uid, messageId);
      refreshConversationLastMessage(db, conv.id);
    }

    const recipientUids = getConversationRecipientUids(db, conv);
    wsHub?.broadcast({
      type: 'chat_message_deleted',
      conversationId: conv.id,
      messageId,
      deletedByUid: req.user.uid,
      recipientUids
    });

    return res.json({ deleted: true, messageId, conversationId: conv.id });
  });

  return router;
}
