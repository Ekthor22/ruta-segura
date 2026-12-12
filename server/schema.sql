CREATE TABLE IF NOT EXISTS devices (
  id TEXT PRIMARY KEY,
  key_hash TEXT NOT NULL,
  name TEXT,
  free_used INTEGER NOT NULL DEFAULT 0,
  created INTEGER NOT NULL,
  rl_hour INTEGER NOT NULL DEFAULT 0,
  rl_count INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS links (
  code TEXT PRIMARY KEY,
  device TEXT,
  chat_id TEXT NOT NULL,
  tutor_name TEXT,
  created INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS links_device ON links(device);
CREATE TABLE IF NOT EXISTS trips (
  id TEXT PRIMARY KEY,
  device TEXT NOT NULL,
  view TEXT NOT NULL UNIQUE,
  name TEXT,
  dest_name TEXT,
  dlat REAL, dlng REAL,
  mode TEXT,
  chats TEXT,
  phones TEXT,
  started INTEGER NOT NULL,
  last_ping INTEGER NOT NULL DEFAULT 0,
  lat REAL, lng REAL, acc REAL, bat INTEGER,
  state TEXT, silent INTEGER NOT NULL DEFAULT 0, reason TEXT,
  ended INTEGER NOT NULL DEFAULT 0,
  dead_alerted INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS trips_active ON trips(ended, last_ping);
CREATE TABLE IF NOT EXISTS points (
  trip TEXT NOT NULL,
  t INTEGER NOT NULL,
  lat REAL NOT NULL,
  lng REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS points_trip ON points(trip, t);
-- v4: tutores con la app (círculo)
CREATE TABLE IF NOT EXISTS invites (
  code TEXT PRIMARY KEY,
  device TEXT NOT NULL,
  created INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS pairs (
  user_device TEXT NOT NULL,
  tutor_device TEXT NOT NULL,
  created INTEGER NOT NULL,
  PRIMARY KEY (user_device, tutor_device)
);
CREATE INDEX IF NOT EXISTS pairs_tutor ON pairs(tutor_device);
CREATE TABLE IF NOT EXISTS push (
  device TEXT PRIMARY KEY,
  token TEXT NOT NULL,
  updated INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS inbox (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  tutor_device TEXT NOT NULL,
  user_device TEXT NOT NULL,
  user_name TEXT,
  level TEXT,
  text TEXT,
  lat REAL, lng REAL,
  created INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS inbox_tutor ON inbox(tutor_device, id);
-- v4.2: audio de emergencia (código de coacción): trozos de ~10 s que el tutor escucha casi en vivo
CREATE TABLE IF NOT EXISTS audio (
  trip TEXT NOT NULL,
  seq INTEGER NOT NULL,
  t INTEGER NOT NULL,
  mime TEXT NOT NULL,
  data BLOB NOT NULL,
  PRIMARY KEY (trip, seq)
);
-- v4.3: fotos de emergencia (cámara frontal al ingresar el código de coacción)
CREATE TABLE IF NOT EXISTS photos (
  trip TEXT NOT NULL,
  seq INTEGER NOT NULL,
  t INTEGER NOT NULL,
  data BLOB NOT NULL,
  PRIMARY KEY (trip, seq)
);
