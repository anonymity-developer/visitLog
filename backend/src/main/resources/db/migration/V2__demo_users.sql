-- Phase 1 demo users. Authentication is a header stub (X-User-Id) until real login is added.
INSERT INTO app_user (id, handle, created_at) VALUES (1, 'demo-a', CURRENT_TIMESTAMP(6));
INSERT INTO app_user (id, handle, created_at) VALUES (2, 'demo-b', CURRENT_TIMESTAMP(6));
