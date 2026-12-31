package com.plainbrowser.engine.messages

import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments

/** The iPhone's migrations up to the one that this store starts from. A new database holds what they lead to, so each counts as done. */
internal val iosStoreMigrations get() = listOf(
    "m1.initial", "m2.engine", "m3.groups", "m4.pending_prekeys", "m4.trust", "m4.account-data", "m5.key-notice", "m6.history-wait",
    "m5.key-notice-quiet", "m7.name-versions", "m8.profile-photos", "m9.media-send", "m10.deleted-for-me", "m11.accept-proof", "m12.hidden",
    "m13.group-photo", "m14.mentions", "m15.list-time", "m16.comment-mentions", "m17.comment-mention-client-at-enqueue",
    "perf_message_indexes", "m18.countdowns", "m19.countdown-effects", "countdown-journal", "m20.gallery", "m21.gallery-pin-time",
    "m22.countdown-unsent-seq", "m23.countdown-short-label", "m24.plain-team", "m25.empty-chat-list-time", "m26.friends-and-deletes",
    "m27.package-mentions", "m28.reaction-evidence",
)

/**
 * The iPhone's store as its migration `m28.reaction-evidence` leaves it, in one step (docs/plan/05, MS-176). SQLite keeps the text of each
 * statement, and it is the iPhone's to the letter: columns that came later stand at the end of their table. Never change it: what comes
 * after it is a migration of its own ([registerStoreMigrations]).
 *
 * Of the rows that those migrations write, a new database has two: the generation of the pins, and the setting that takes deleted words out of
 * the index. All others repair or carry over what older versions left.
 */
internal fun createStoreBaseline(db: Database) {
    for (statement in tables() + indexes() + triggers()) db.execute(statement)
    db.execute("INSERT INTO trust_state (id, generation) VALUES (1, 0)")
    db.execute("INSERT INTO message_search (message_search, rank) VALUES ('secure-delete', 1)")
    for (migration in iosStoreMigrations) db.execute("INSERT INTO grdb_migrations (identifier) VALUES (?)", arguments(migration))
}

// Functions, not values: the texts are needed once in the life of a database, and need not stay in memory after it. The lines of each text
// begin where the iPhone's begin.
private fun tables() = listOf(
    """CREATE TABLE account (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  account_id TEXT NOT NULL,
  device_id TEXT NOT NULL,
  device_key_hash BLOB NOT NULL,
  self_contact_id INTEGER NOT NULL,
  handle TEXT NOT NULL,
  member_number INTEGER,
  read_receipts INTEGER NOT NULL DEFAULT 1,
  device_list_version INTEGER NOT NULL DEFAULT 0,
  queue_committed INTEGER NOT NULL DEFAULT 0,
  queue_acked INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
)""",
    """CREATE TABLE attachment (
  id INTEGER PRIMARY KEY,
  message_id INTEGER REFERENCES message(id) ON DELETE CASCADE,
  server_id TEXT,
  position INTEGER NOT NULL DEFAULT 0,
  kind INTEGER NOT NULL,
  direction INTEGER NOT NULL,
  byte_size INTEGER NOT NULL,
  sha256 BLOB,
  key BLOB,
  mime TEXT,
  width INTEGER,
  height INTEGER,
  duration_ms INTEGER,
  state INTEGER NOT NULL,
  file_name TEXT,
  expires_at INTEGER,
  attempts INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL
, title TEXT, thumb BLOB, prepared INTEGER NOT NULL DEFAULT 1, next_attempt_at INTEGER NOT NULL DEFAULT 0, auto INTEGER NOT NULL DEFAULT 0)""",
    """CREATE TABLE block (
  account_id TEXT PRIMARY KEY NOT NULL,
  blocked_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE chat_delete (
  conversation TEXT NOT NULL,
  delete_id TEXT NOT NULL,
  through INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (conversation, delete_id)
) WITHOUT ROWID""",
    """CREATE TABLE "comment_mention" (
  comment_id TEXT NOT NULL,
  host TEXT NOT NULL,
  page TEXT,
  created_at INTEGER NOT NULL,
  last_attempt_at INTEGER NOT NULL,
  recipient_account TEXT NOT NULL,
  client_id BLOB,
  state INTEGER NOT NULL,
  post_unknown INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (comment_id, recipient_account)
) WITHOUT ROWID""",
    """CREATE TABLE comment_mention_removed (
  comment_id TEXT PRIMARY KEY NOT NULL,
  removed_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE comment_retraction (
  comment_id TEXT PRIMARY KEY NOT NULL,
  host TEXT NOT NULL,
  tapped_at INTEGER NOT NULL,
  phase INTEGER NOT NULL DEFAULT 0,
  unknown INTEGER NOT NULL DEFAULT 0,
  needs_mine INTEGER NOT NULL DEFAULT 0,
  last_sent_at INTEGER,
  unsends_done INTEGER NOT NULL DEFAULT 0
) WITHOUT ROWID""",
    """CREATE TABLE contact (
  id INTEGER PRIMARY KEY,
  account_id TEXT NOT NULL UNIQUE,
  handle TEXT,
  display_name TEXT,
  avatar_attachment_id INTEGER,
  account_key BLOB,
  key_state INTEGER NOT NULL DEFAULT 0,
  device_list_version INTEGER NOT NULL DEFAULT 0,
  device_list BLOB,
  candidate_list BLOB,
  candidate_q INTEGER,
  state INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL
, verified_at INTEGER, verified_method INTEGER, trust_record BLOB, name_at INTEGER NOT NULL DEFAULT 0, photo_at INTEGER NOT NULL DEFAULT 0, photo_pending_id INTEGER)""",
    """CREATE TABLE contact_device (
  contact_id INTEGER NOT NULL REFERENCES contact(id) ON DELETE CASCADE,
  device_id TEXT NOT NULL,
  signing_key BLOB NOT NULL,
  added_in INTEGER NOT NULL,
  removed INTEGER NOT NULL DEFAULT 0,
  removed_at_q INTEGER,
  removal_learned_at INTEGER,
  PRIMARY KEY (contact_id, device_id)
) WITHOUT ROWID""",
    """CREATE TABLE contact_list (
  contact_id INTEGER NOT NULL REFERENCES contact(id) ON DELETE CASCADE,
  list_hash BLOB NOT NULL,
  version INTEGER NOT NULL,
  list BLOB NOT NULL,
  current_chain INTEGER NOT NULL DEFAULT 1,
  PRIMARY KEY (contact_id, list_hash)
) WITHOUT ROWID""",
    """CREATE TABLE conversation (
  id INTEGER PRIMARY KEY,
  server_id TEXT NOT NULL UNIQUE,
  kind INTEGER NOT NULL,
  state INTEGER NOT NULL,
  title TEXT,
  avatar_attachment_id INTEGER,
  membership_version INTEGER NOT NULL DEFAULT 0,
  send_version INTEGER NOT NULL DEFAULT 0,
  ingest_seq INTEGER NOT NULL DEFAULT 0,
  request_generation INTEGER,
  last_seq INTEGER NOT NULL DEFAULT 0,
  read_seq INTEGER NOT NULL DEFAULT 0,
  read_seq_sent INTEGER NOT NULL DEFAULT 0,
  cleared_seq INTEGER NOT NULL DEFAULT 0,
  unread_count INTEGER NOT NULL DEFAULT 0,
  unread_badge INTEGER NOT NULL DEFAULT 0,
  unread_pings INTEGER NOT NULL DEFAULT 0,
  summary_unread INTEGER NOT NULL DEFAULT 0,
  summary_last_seq INTEGER NOT NULL DEFAULT 0,
  marked_unread INTEGER NOT NULL DEFAULT 0,
  pin_order INTEGER,
  muted_until INTEGER,
  last_activity_at INTEGER NOT NULL,
  preview_message_id INTEGER,
  push_ref TEXT,
  created_at INTEGER NOT NULL
, peer_contact_id INTEGER, outgoing_request INTEGER NOT NULL DEFAULT 0, profile_sent INTEGER NOT NULL DEFAULT 0, added_by_contact_id INTEGER, title_seq INTEGER NOT NULL DEFAULT 0, profile_photo_ref BLOB, profile_photo_hash BLOB, profile_photo_expires INTEGER, accept_proven INTEGER NOT NULL DEFAULT 0, accept_owed INTEGER NOT NULL DEFAULT 0, accepted_contact_id INTEGER NOT NULL DEFAULT 0, accept_refused INTEGER NOT NULL DEFAULT 0, hides_media INTEGER NOT NULL DEFAULT 0, photo_pending_id INTEGER, photo_seq INTEGER NOT NULL DEFAULT 0, photo_hash BLOB, photo_by INTEGER, photo_repeat INTEGER NOT NULL DEFAULT 0, photo_fresh_until INTEGER NOT NULL DEFAULT 0)""",
    """CREATE TABLE countdown (
  message_id INTEGER PRIMARY KEY REFERENCES message(id) ON DELETE CASCADE,
  conversation_id INTEGER NOT NULL,
  sender_account TEXT NOT NULL,
  client_id BLOB NOT NULL,
  duration_s INTEGER NOT NULL,
  line INTEGER,
  void INTEGER NOT NULL DEFAULT 0
, unsent_seq INTEGER, short_label TEXT, short_label_source TEXT)""",
    """CREATE TABLE countdown_account_meta (
  account_tag TEXT PRIMARY KEY,
  read_lc INTEGER NOT NULL DEFAULT -1,
  full_read_lc INTEGER NOT NULL DEFAULT -1
) WITHOUT ROWID""",
    """CREATE TABLE countdown_action (
  account_tag TEXT NOT NULL,
  lc INTEGER NOT NULL,
  key TEXT NOT NULL,
  client_id BLOB NOT NULL,
  value INTEGER NOT NULL,
  moment_ms INTEGER,
  tapped_at_ms INTEGER NOT NULL,
  sent_state INTEGER NOT NULL,
  sent_seq INTEGER,
  post_end INTEGER NOT NULL DEFAULT 0,
  unread INTEGER NOT NULL DEFAULT 0,
  from_row INTEGER NOT NULL DEFAULT 0,
  expires_at_ms INTEGER NOT NULL,
  target_conversation_id TEXT,
  target_sender TEXT,
  target_client_id TEXT,
  PRIMARY KEY (account_tag, lc)
) WITHOUT ROWID""",
    """CREATE TABLE countdown_card_local (
  account_tag TEXT NOT NULL DEFAULT '',
  key TEXT NOT NULL,
  activity_id TEXT NOT NULL,
  is_local INTEGER NOT NULL DEFAULT 0,
  seen INTEGER NOT NULL DEFAULT 0,
  verified INTEGER NOT NULL DEFAULT 0,
  ending INTEGER NOT NULL DEFAULT 0,
  stop_end_open INTEGER NOT NULL DEFAULT 0,
  seen_drain INTEGER, seen_lc INTEGER,
  PRIMARY KEY (account_tag, key, activity_id)
) WITHOUT ROWID""",
    """CREATE TABLE countdown_chat_cut (
  account_tag TEXT NOT NULL,
  conversation_server_id TEXT NOT NULL,
  leaves_seen INTEGER NOT NULL DEFAULT 0,
  leaves_cut INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (account_tag, conversation_server_id)
) WITHOUT ROWID""",
    """CREATE TABLE countdown_cut (
  account_tag TEXT NOT NULL,
  key TEXT NOT NULL,
  cut_lc INTEGER NOT NULL,
  provisional_at_ms INTEGER,
  expires_at_ms INTEGER NOT NULL,
  PRIMARY KEY (account_tag, key)
) WITHOUT ROWID""",
    """CREATE TABLE countdown_event (
  account TEXT NOT NULL,
  client_id BLOB NOT NULL,
  conversation_id INTEGER NOT NULL,
  target_sender TEXT NOT NULL,
  target_client BLOB NOT NULL,
  kind INTEGER NOT NULL,
  answer TEXT,
  seq INTEGER,
  at INTEGER, author_device TEXT,
  PRIMARY KEY (account, client_id)
) WITHOUT ROWID""",
    """CREATE TABLE countdown_known (
  conversation_id INTEGER NOT NULL,
  sender_account TEXT NOT NULL,
  client_id BLOB NOT NULL,
  created_at INTEGER,
  PRIMARY KEY (conversation_id, sender_account, client_id)
) WITHOUT ROWID""",
    """CREATE TABLE "countdown_local" (
  account_tag TEXT NOT NULL DEFAULT '',
  key TEXT NOT NULL,
  scheduled_for INTEGER,
  fired INTEGER NOT NULL DEFAULT 0,
  activity_id TEXT,
  activity_boot INTEGER,
  dismissed INTEGER NOT NULL DEFAULT 0,
  suppressed INTEGER NOT NULL DEFAULT 0,
  rem_state INTEGER NOT NULL DEFAULT 0,
  rem_fire_ms INTEGER,
  rem_arming_fire_ms INTEGER,
  rem_redacted INTEGER NOT NULL DEFAULT 0,
  rem_decided_consumed INTEGER NOT NULL DEFAULT 0,
  verification_end_ms INTEGER,
  stop_mark INTEGER NOT NULL DEFAULT 0,
  stop_remove_open INTEGER NOT NULL DEFAULT 0,
  seen_boot INTEGER,
  gone_boot INTEGER,
  delivered_end_ms INTEGER,
  chat_opened INTEGER NOT NULL DEFAULT 0,
  row_answered_nothing INTEGER NOT NULL DEFAULT 0,
  start_intent TEXT, stop_lc INTEGER, cant_rem_applied_lc INTEGER,
  PRIMARY KEY (account_tag, key)
) WITHOUT ROWID""",
    """CREATE TABLE draft (
  conversation_id INTEGER PRIMARY KEY REFERENCES conversation(id) ON DELETE CASCADE,
  body TEXT NOT NULL,
  reply_to_id INTEGER REFERENCES message(id) ON DELETE SET NULL,
  attachments BLOB,
  updated_at INTEGER NOT NULL
, mentions TEXT)""",
    """CREATE TABLE engine_value (
  key TEXT PRIMARY KEY NOT NULL,
  value BLOB NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE file_removal (name TEXT PRIMARY KEY NOT NULL) WITHOUT ROWID""",
    """CREATE TABLE friend (
  account_id TEXT PRIMARY KEY,
  handle TEXT NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE gallery_link (
  message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
  position INTEGER NOT NULL,
  conversation_id INTEGER NOT NULL,
  sort_key INTEGER NOT NULL,
  url TEXT NOT NULL,
  PRIMARY KEY (message_id, position)
) WITHOUT ROWID""",
    """CREATE TABLE gallery_link_todo (
  message_id INTEGER PRIMARY KEY REFERENCES message(id) ON DELETE CASCADE,
  conversation_id INTEGER NOT NULL
)""",
    """CREATE TABLE gallery_pin (
  conversation TEXT NOT NULL,
  item TEXT NOT NULL,
  pinned_order INTEGER NOT NULL,
  local_only INTEGER NOT NULL DEFAULT 0, pinned_at INTEGER,
  PRIMARY KEY (conversation, item)
) WITHOUT ROWID""",
    """CREATE TABLE gallery_pin_gone (
  conversation_id INTEGER NOT NULL,
  client_id BLOB NOT NULL,
  PRIMARY KEY (conversation_id, client_id)
) WITHOUT ROWID""",
    """CREATE TABLE held_commit (
  id INTEGER PRIMARY KEY,
  queue_number INTEGER NOT NULL,
  seq INTEGER NOT NULL,
  conversation_server_id TEXT NOT NULL,
  actor_account TEXT NOT NULL,
  change BLOB NOT NULL,
  received_at INTEGER NOT NULL
)""",
    """CREATE TABLE held_envelope (
  id INTEGER PRIMARY KEY,
  queue_number INTEGER NOT NULL,
  seq INTEGER NOT NULL,
  conversation_server_id TEXT NOT NULL,
  sender_account TEXT NOT NULL,
  sender_device TEXT NOT NULL,
  client_id BLOB NOT NULL,
  reason INTEGER NOT NULL,
  plaintext BLOB NOT NULL,
  received_at INTEGER NOT NULL
, server_at INTEGER)""",
    """CREATE TABLE hidden_mark (
  conversation TEXT NOT NULL,
  message TEXT NOT NULL,
  local_only INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (conversation, message)
) WITHOUT ROWID""",
    """CREATE TABLE history_forget (
  record_id BLOB PRIMARY KEY NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE history_inbox (
  record_id BLOB PRIMARY KEY NOT NULL,
  conversation_server_id TEXT NOT NULL,
  seq INTEGER NOT NULL,
  record BLOB NOT NULL,
  received_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE history_out (
  record_id BLOB PRIMARY KEY NOT NULL,
  record BLOB NOT NULL,
  created_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE history_ref (
  target BLOB NOT NULL,
  record_id BLOB NOT NULL,
  PRIMARY KEY (target, record_id)
) WITHOUT ROWID""",
    """CREATE TABLE history_seed (
  message_id INTEGER PRIMARY KEY NOT NULL
)""",
    """CREATE TABLE history_seen (
  record_id BLOB PRIMARY KEY NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE history_wait (
  record_id BLOB PRIMARY KEY NOT NULL,
  sender_account TEXT NOT NULL,
  record BLOB NOT NULL,
  ready INTEGER NOT NULL DEFAULT 0,
  parked_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE key_notice (
  id INTEGER PRIMARY KEY,
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  contact_id INTEGER NOT NULL REFERENCES contact(id) ON DELETE CASCADE,
  sort_key INTEGER NOT NULL,
  at INTEGER NOT NULL,
  devices INTEGER NOT NULL DEFAULT 0,
  accepted_at INTEGER
, quiet INTEGER NOT NULL DEFAULT 0)""",
    """CREATE TABLE member (
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  contact_id INTEGER NOT NULL REFERENCES contact(id),
  joined_version INTEGER NOT NULL,
  left_version INTEGER,
  role INTEGER NOT NULL DEFAULT 0,
  delivered_seq INTEGER NOT NULL DEFAULT 0,
  read_seq INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (conversation_id, contact_id, joined_version)
) WITHOUT ROWID""",
    """CREATE TABLE membership_change (
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  version INTEGER NOT NULL,
  seq INTEGER NOT NULL,
  received INTEGER NOT NULL DEFAULT 1,
  actor_id INTEGER NOT NULL REFERENCES contact(id),
  commit_hash BLOB NOT NULL,
  change BLOB NOT NULL,
  PRIMARY KEY (conversation_id, version, seq)
) WITHOUT ROWID""",
    """CREATE TABLE message (
  id INTEGER PRIMARY KEY,
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  author_id INTEGER NOT NULL REFERENCES contact(id),
  client_id BLOB NOT NULL,
  seq INTEGER,
  sort_key INTEGER NOT NULL,
  membership_version INTEGER NOT NULL,
  sent_at INTEGER NOT NULL,
  server_at INTEGER,
  kind INTEGER NOT NULL,
  state INTEGER NOT NULL,
  body TEXT,
  card_url TEXT,
  card_title TEXT,
  card_caption TEXT,
  card_author TEXT,
  card_data BLOB,
  reply_to_id INTEGER REFERENCES message(id) ON DELETE SET NULL,
  reply_to_author_id INTEGER,
  reply_to_client_id BLOB,
  notify INTEGER NOT NULL DEFAULT 0,
  mentions_me INTEGER NOT NULL DEFAULT 0,
  counted INTEGER NOT NULL DEFAULT 0,
  edit_count INTEGER NOT NULL DEFAULT 0,
  edited_at INTEGER,
  last_effect_seq INTEGER NOT NULL DEFAULT 0
, delivered INTEGER NOT NULL DEFAULT 0, read INTEGER NOT NULL DEFAULT 0, author_device TEXT, snapshot_seq INTEGER NOT NULL DEFAULT 0, mentions TEXT, team TEXT)""",
    """CREATE TABLE message_deleted (
  target BLOB PRIMARY KEY NOT NULL,
  seq INTEGER NOT NULL DEFAULT 0,
  at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE message_edit (
  message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
  edit_index INTEGER NOT NULL,
  body TEXT,
  card_url TEXT,
  card_title TEXT,
  card_caption TEXT,
  card_author TEXT,
  card_data BLOB,
  edited_at INTEGER NOT NULL,
  seq INTEGER NOT NULL,
  PRIMARY KEY (message_id, edit_index)
) WITHOUT ROWID""",
    """CREATE TABLE message_evidence (
  id INTEGER PRIMARY KEY,
  message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
  seq INTEGER NOT NULL,
  author_device TEXT NOT NULL,
  evidence BLOB NOT NULL,
  keep_until INTEGER NOT NULL
)""",
    """CREATE TABLE message_exclusion (
  message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
  contact_id INTEGER NOT NULL REFERENCES contact(id) ON DELETE CASCADE,
  content BLOB,
  copy_client_id BLOB,
  copy_seq INTEGER,
  delivered INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (message_id, contact_id)
) WITHOUT ROWID""",
    """CREATE VIRTUAL TABLE message_search USING fts5(
  body, card_title, card_caption, card_author,
  content='message', content_rowid='id',
  tokenize='unicode61 remove_diacritics 2', prefix='1 2 3'
)""",
    """CREATE TABLE outbox (
  id INTEGER PRIMARY KEY,
  client_id BLOB NOT NULL UNIQUE,
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  message_id INTEGER REFERENCES message(id) ON DELETE CASCADE,
  kind INTEGER NOT NULL,
  content BLOB NOT NULL,
  membership_version INTEGER,
  bundle BLOB,
  bundle_hash BLOB,
  state INTEGER NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  next_attempt_at INTEGER NOT NULL,
  last_error TEXT,
  source INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
, countdown_action_lc INTEGER)""",
    """CREATE TABLE own_prekey (
  prekey_id BLOB PRIMARY KEY NOT NULL,
  public_key BLOB NOT NULL,
  not_before INTEGER NOT NULL,
  not_after INTEGER NOT NULL,
  state INTEGER NOT NULL,
  retired_at INTEGER,
  watermark INTEGER,
  delete_by INTEGER NOT NULL
, signed_pk BLOB, signed_sig BLOB) WITHOUT ROWID""",
    """CREATE TABLE package_mention (
  key TEXT NOT NULL,
  message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
  conversation_id INTEGER NOT NULL,
  sort_key INTEGER NOT NULL,
  PRIMARY KEY (key, message_id)
) WITHOUT ROWID""",
    """CREATE TABLE package_mention_todo (
  message_id INTEGER PRIMARY KEY REFERENCES message(id) ON DELETE CASCADE
)""",
    """CREATE TABLE peer_prekey (
  contact_id INTEGER NOT NULL,
  device_id TEXT NOT NULL,
  not_before INTEGER NOT NULL,
  not_after INTEGER NOT NULL,
  prekey_id BLOB NOT NULL,
  signed_prekey BLOB NOT NULL,
  fetched_at INTEGER NOT NULL,
  PRIMARY KEY (contact_id, device_id, not_before),
  FOREIGN KEY (contact_id, device_id) REFERENCES contact_device(contact_id, device_id) ON DELETE CASCADE
) WITHOUT ROWID""",
    """CREATE TABLE pending_effect (
  id INTEGER PRIMARY KEY,
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  target_author_id INTEGER NOT NULL,
  target_client_id BLOB NOT NULL,
  seq INTEGER NOT NULL,
  sent_at INTEGER NOT NULL,
  effect BLOB NOT NULL
, parked_at INTEGER NOT NULL DEFAULT 0)""",
    """CREATE TABLE pending_rebind (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  device_id TEXT NOT NULL,
  device_key_hash BLOB NOT NULL,
  idempotency_key BLOB NOT NULL,
  request BLOB NOT NULL,
  created_at INTEGER NOT NULL
)""",
    """CREATE TABLE queue_hold (
  queue_number INTEGER NOT NULL,
  attachment_id INTEGER NOT NULL REFERENCES attachment(id) ON DELETE CASCADE,
  since INTEGER NOT NULL,
  PRIMARY KEY (queue_number, attachment_id)
) WITHOUT ROWID""",
    """CREATE TABLE reaction (
  message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
  reactor_id INTEGER NOT NULL REFERENCES contact(id),
  emoji TEXT,
  client_id BLOB NOT NULL,
  seq INTEGER NOT NULL,
  sent_at INTEGER NOT NULL, answer TEXT, evidence BLOB, keep_until INTEGER,
  PRIMARY KEY (message_id, reactor_id)
) WITHOUT ROWID""",
    """CREATE TABLE receive_failure (
  conversation_server_id TEXT NOT NULL,
  sender_account TEXT NOT NULL,
  sender_device TEXT NOT NULL,
  client_id BLOB NOT NULL,
  result INTEGER NOT NULL,
  message_id INTEGER REFERENCES message(id) ON DELETE SET NULL,
  at INTEGER NOT NULL,
  resend_requests INTEGER NOT NULL DEFAULT 0,
  last_request_at INTEGER,
  PRIMARY KEY (conversation_server_id, sender_account, sender_device, client_id)
) WITHOUT ROWID""",
    """CREATE TABLE replay (
  sender_account TEXT NOT NULL,
  sender_device TEXT NOT NULL,
  client_id BLOB NOT NULL,
  sent_at INTEGER NOT NULL,
  PRIMARY KEY (sender_account, sender_device, client_id)
) WITHOUT ROWID""",
    """CREATE TABLE report_outbox (
  report_id BLOB PRIMARY KEY NOT NULL,
  request BLOB NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  next_attempt_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE sent_audience (
  client_id BLOB NOT NULL REFERENCES sent_record(client_id) ON DELETE CASCADE,
  device_id TEXT NOT NULL,
  answers INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (client_id, device_id)
) WITHOUT ROWID""",
    """CREATE TABLE sent_record (
  client_id BLOB PRIMARY KEY NOT NULL,
  conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
  target_client_id BLOB,
  header BLOB NOT NULL,
  body BLOB NOT NULL,
  sent_at INTEGER NOT NULL
) WITHOUT ROWID""",
    """CREATE TABLE team_send (
  client_id BLOB PRIMARY KEY,
  state INTEGER NOT NULL,
  at INTEGER NOT NULL
, server_at INTEGER) WITHOUT ROWID""",
    """CREATE TABLE trust_state (
  id INTEGER PRIMARY KEY CHECK (id = 1),
  generation INTEGER NOT NULL
)""",
)

private fun indexes() = listOf(
    """CREATE INDEX attachment_on_message ON attachment(message_id)""",
    """CREATE INDEX attachment_on_open ON attachment(state, expires_at) WHERE state IN (0, 1, 3, 10, 11, 12)""",
    """CREATE INDEX attachment_on_server ON attachment(server_id) WHERE server_id IS NOT NULL""",
    """CREATE INDEX comment_mention_on_recipient ON comment_mention(recipient_account, created_at)""",
    """CREATE INDEX conversation_on_list ON conversation(state, last_activity_at)""",
    """CREATE UNIQUE INDEX conversation_on_pin ON conversation(pin_order) WHERE pin_order IS NOT NULL""",
    """CREATE INDEX countdown_action_by_key ON countdown_action (account_tag, key, lc)""",
    """CREATE UNIQUE INDEX countdown_action_client ON countdown_action (account_tag, client_id)""",
    """CREATE INDEX countdown_action_expiry ON countdown_action (expires_at_ms)""",
    """CREATE INDEX countdown_action_unread ON countdown_action (account_tag, key) WHERE unread = 1""",
    """CREATE INDEX countdown_event_on_target ON countdown_event(conversation_id, target_sender, target_client)""",
    """CREATE INDEX countdown_known_on_conversation ON countdown_known(conversation_id)""",
    """CREATE INDEX countdown_on_sender ON countdown(conversation_id, sender_account)""",
    """CREATE INDEX draft_on_reply_to ON draft(reply_to_id) WHERE reply_to_id IS NOT NULL""",
    """CREATE INDEX gallery_link_on_conversation ON gallery_link(conversation_id, sort_key, message_id, position)""",
    """CREATE INDEX gallery_link_todo_on_conversation ON gallery_link_todo(conversation_id)""",
    """CREATE INDEX held_commit_on_conversation ON held_commit(conversation_server_id, queue_number)""",
    """CREATE INDEX held_envelope_on_received ON held_envelope(received_at)""",
    """CREATE INDEX held_envelope_on_sender ON held_envelope(sender_account)""",
    """CREATE INDEX history_inbox_on_conversation ON history_inbox(conversation_server_id, seq)""",
    """CREATE INDEX history_wait_on_sender ON history_wait(sender_account, ready)""",
    """CREATE INDEX key_notice_on_contact ON key_notice(contact_id) WHERE accepted_at IS NULL""",
    """CREATE INDEX key_notice_on_conversation ON key_notice(conversation_id, sort_key)""",
    """CREATE INDEX member_on_contact ON member(contact_id)""",
    """CREATE INDEX message_evidence_on_keep ON message_evidence(keep_until)""",
    """CREATE INDEX message_evidence_on_message ON message_evidence(message_id, seq)""",
    """CREATE INDEX message_on_card_url ON message(card_url) WHERE kind = 2 AND card_url IS NOT NULL""",
    """CREATE UNIQUE INDEX message_on_client ON message(conversation_id, author_id, client_id)""",
    """CREATE INDEX message_on_conversation_author_seq ON message(conversation_id, author_id, seq)""",
    """CREATE INDEX message_on_conversation_client ON message(conversation_id, client_id)""",
    """CREATE INDEX message_on_conversation_seq ON message(conversation_id, seq)""",
    """CREATE INDEX message_on_conversation_sort ON message(conversation_id, sort_key)""",
    """CREATE INDEX message_on_file ON message(conversation_id, sort_key) WHERE kind = 6""",
    """CREATE INDEX message_on_media ON message(conversation_id, sort_key) WHERE kind = 1""",
    """CREATE INDEX message_on_mentions ON message(conversation_id, sort_key) WHERE mentions_me = 1""",
    """CREATE INDEX message_on_reply_to ON message(reply_to_id) WHERE reply_to_id IS NOT NULL""",
    """CREATE INDEX message_on_unresolved_reply ON message(conversation_id, reply_to_author_id, reply_to_client_id) WHERE reply_to_id IS NULL AND reply_to_client_id IS NOT NULL""",
    """CREATE INDEX outbox_on_conversation ON outbox(conversation_id, id)""",
    """CREATE INDEX outbox_on_due ON outbox(state, next_attempt_at)""",
    """CREATE INDEX outbox_on_message ON outbox(message_id) WHERE message_id IS NOT NULL""",
    """CREATE INDEX package_mention_on_message ON package_mention(message_id)""",
    """CREATE INDEX pending_effect_on_sent ON pending_effect(sent_at)""",
    """CREATE INDEX pending_effect_on_target ON pending_effect(conversation_id, target_author_id, target_client_id)""",
    """CREATE INDEX queue_hold_on_attachment ON queue_hold(attachment_id)""",
    """CREATE INDEX reaction_on_client_id ON reaction(client_id)""",
    """CREATE INDEX receive_failure_on_at ON receive_failure(at)""",
    """CREATE INDEX receive_failure_on_message ON receive_failure(message_id) WHERE message_id IS NOT NULL""",
    """CREATE INDEX replay_on_sent ON replay(sent_at)""",
    """CREATE INDEX sent_record_on_conversation ON sent_record(conversation_id)""",
    """CREATE INDEX sent_record_on_sent ON sent_record(sent_at)""",
)

private fun triggers() = listOf(
    """CREATE TRIGGER attachment_file_ad AFTER DELETE ON attachment WHEN old.file_name IS NOT NULL BEGIN
  INSERT OR IGNORE INTO file_removal (name) VALUES (old.file_name);
END""",
    """CREATE TRIGGER attachment_file_au AFTER UPDATE OF file_name ON attachment
  WHEN old.file_name IS NOT NULL AND (new.file_name IS NULL OR new.file_name != old.file_name) BEGIN
  INSERT OR IGNORE INTO file_removal (name) VALUES (old.file_name);
END""",
    """CREATE TRIGGER countdown_remember_insert AFTER INSERT ON countdown BEGIN
  INSERT OR IGNORE INTO countdown_known (conversation_id, sender_account, client_id, created_at)
  VALUES (
    NEW.conversation_id,
    NEW.sender_account,
    NEW.client_id,
    (SELECT server_at FROM message WHERE id = NEW.message_id)
  );
END""",
    """CREATE TRIGGER countdown_remember_server_at AFTER UPDATE OF server_at ON message
  WHEN NEW.server_at IS NOT NULL BEGIN
  UPDATE countdown_known
  SET created_at = NEW.server_at
  WHERE conversation_id = NEW.conversation_id
    AND client_id = NEW.client_id
    AND sender_account = (SELECT account_id FROM contact WHERE id = NEW.author_id);
END""",
    """CREATE TRIGGER gallery_link_ai AFTER INSERT ON message
  WHEN new.state != 4 AND (new.kind = 2 OR instr(new.body, '.') > 0 OR instr(new.body, '://') > 0)
BEGIN
  INSERT OR IGNORE INTO gallery_link_todo (message_id, conversation_id) VALUES (new.id, new.conversation_id);
END""",
    """CREATE TRIGGER gallery_link_au AFTER UPDATE OF body, card_url, sort_key, state, mentions ON message
BEGIN
  INSERT OR IGNORE INTO gallery_link_todo (message_id, conversation_id)
    SELECT new.id, new.conversation_id WHERE new.state != 4 AND (
      new.kind = 2 OR instr(new.body, '.') > 0 OR instr(new.body, '://') > 0
      OR EXISTS (SELECT 1 FROM gallery_link WHERE message_id = new.id));
  DELETE FROM gallery_link WHERE message_id = new.id;
END""",
    """CREATE TRIGGER gallery_pin_gone_deleted AFTER DELETE ON message
  WHEN EXISTS (SELECT 1 FROM conversation c JOIN gallery_pin p ON p.conversation = c.server_id WHERE c.id = old.conversation_id)
BEGIN
  INSERT OR IGNORE INTO gallery_pin_gone (conversation_id, client_id) VALUES (old.conversation_id, old.client_id);
END""",
    """CREATE TRIGGER gallery_pin_gone_unsent AFTER UPDATE OF state ON message
  WHEN new.state = 4 AND old.state != 4
    AND EXISTS (SELECT 1 FROM conversation c JOIN gallery_pin p ON p.conversation = c.server_id WHERE c.id = new.conversation_id)
BEGIN
  INSERT OR IGNORE INTO gallery_pin_gone (conversation_id, client_id) VALUES (new.conversation_id, new.client_id);
END""",
    """CREATE TRIGGER message_search_ad AFTER DELETE ON message BEGIN
  INSERT INTO message_search(message_search, rowid, body, card_title, card_caption, card_author)
  VALUES ('delete', old.id, old.body, old.card_title, old.card_caption, old.card_author);
END""",
    """CREATE TRIGGER message_search_ai AFTER INSERT ON message BEGIN
  INSERT INTO message_search(rowid, body, card_title, card_caption, card_author)
  VALUES (new.id, new.body, new.card_title, new.card_caption, new.card_author);
END""",
    """CREATE TRIGGER message_search_au AFTER UPDATE OF body, card_title, card_caption, card_author ON message BEGIN
  INSERT INTO message_search(message_search, rowid, body, card_title, card_caption, card_author)
  VALUES ('delete', old.id, old.body, old.card_title, old.card_caption, old.card_author);
  INSERT INTO message_search(rowid, body, card_title, card_caption, card_author)
  VALUES (new.id, new.body, new.card_title, new.card_caption, new.card_author);
END""",
    """CREATE TRIGGER package_mention_ai AFTER INSERT ON message
  WHEN new.state != 4 AND new.body GLOB '*[0-9]*[0-9]*[0-9]*[0-9]*[0-9]*[0-9]*'
BEGIN
  INSERT OR IGNORE INTO package_mention_todo (message_id) VALUES (new.id);
END""",
    """CREATE TRIGGER package_mention_au AFTER UPDATE OF body, state, sort_key ON message
BEGIN
  DELETE FROM package_mention WHERE message_id = new.id;
  INSERT OR IGNORE INTO package_mention_todo (message_id)
    SELECT new.id WHERE new.state != 4 AND new.body GLOB '*[0-9]*[0-9]*[0-9]*[0-9]*[0-9]*[0-9]*';
END""",
    """CREATE TRIGGER trust_account_au AFTER UPDATE OF account_id, device_id, handle ON account BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_contact_ad AFTER DELETE ON contact BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_contact_ai AFTER INSERT ON contact BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_contact_au AFTER UPDATE ON contact BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_contact_device_ad AFTER DELETE ON contact_device BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_contact_device_ai AFTER INSERT ON contact_device BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_contact_device_au AFTER UPDATE ON contact_device BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_conversation_ad AFTER DELETE ON conversation BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_conversation_ai AFTER INSERT ON conversation BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_conversation_au AFTER UPDATE OF kind, state, title, avatar_attachment_id, membership_version, muted_until, push_ref ON conversation BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_member_ad AFTER DELETE ON member BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_member_ai AFTER INSERT ON member BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
    """CREATE TRIGGER trust_member_au AFTER UPDATE ON member BEGIN
  UPDATE trust_state SET generation = generation + 1 WHERE id = 1;
END""",
)
