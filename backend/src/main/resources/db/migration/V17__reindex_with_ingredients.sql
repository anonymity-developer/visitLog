-- The indexing prompt now asks for main ingredients and broader dish categories (탕수육 → 돼지고기, 고기 요리),
-- so every visit is indexed again. Only queue rows are removed: the current tags stay searchable until the
-- worker's backfill re-queues the visit and replaces them.
DELETE FROM visit_tagging;
