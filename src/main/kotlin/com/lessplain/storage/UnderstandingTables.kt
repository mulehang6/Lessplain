package com.lessplain.storage

/** 唯一的建库定义。业务表是事实来源，定位表可以从当前版本重建。 */
internal val understandingTables = listOf(
    """CREATE TABLE IF NOT EXISTS contexts (
        token TEXT PRIMARY KEY, project_id TEXT NOT NULL, data TEXT NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS questions (
        id TEXT PRIMARY KEY, context_token TEXT NOT NULL REFERENCES contexts(token),
        owner_record_id TEXT, text TEXT NOT NULL, status TEXT NOT NULL, data TEXT NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS records (
        id TEXT PRIMARY KEY, parent_id TEXT, current_revision INTEGER NOT NULL, created_at INTEGER NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS record_versions (
        record_id TEXT NOT NULL REFERENCES records(id), revision INTEGER NOT NULL,
        question_text TEXT NOT NULL, answer_text TEXT NOT NULL, data TEXT NOT NULL, display_title TEXT,
        PRIMARY KEY(record_id, revision))""",
    """CREATE TABLE IF NOT EXISTS answers (
        id TEXT PRIMARY KEY, question_id TEXT NOT NULL REFERENCES questions(id),
        answer_text TEXT NOT NULL, data TEXT NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS requests (
        request_id TEXT PRIMARY KEY, operation TEXT NOT NULL, payload_hash TEXT NOT NULL, response TEXT NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS browse_state (
        record_id TEXT PRIMARY KEY REFERENCES records(id), data TEXT NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS material_references (
        graph_id TEXT NOT NULL REFERENCES records(id) ON DELETE CASCADE, node_id TEXT NOT NULL,
        tutorial_kind TEXT NOT NULL, tutorial_id TEXT NOT NULL, step_id TEXT NOT NULL,
        PRIMARY KEY(graph_id, node_id, tutorial_kind, tutorial_id, step_id))""",
    """CREATE TABLE IF NOT EXISTS review_notes (
        record_id TEXT NOT NULL REFERENCES records(id) ON DELETE CASCADE,
        comparison TEXT NOT NULL, data TEXT NOT NULL)""",
    """CREATE TABLE IF NOT EXISTS source_lookup (
        record_id TEXT NOT NULL REFERENCES records(id) ON DELETE CASCADE,
        node_id TEXT, label TEXT NOT NULL, path TEXT NOT NULL, symbol TEXT,
        fragment TEXT NOT NULL, secondary INTEGER NOT NULL, ref_record TEXT, ref_node TEXT,
        role TEXT, version TEXT NOT NULL, start_line INTEGER, end_line INTEGER)""",
)

internal val understandingIndexes = listOf(
    "idx_records_created ON records(created_at DESC)",
    "idx_records_parent ON records(parent_id,created_at DESC,id DESC)",
    "idx_questions_owner ON questions(owner_record_id,status)",
    "idx_questions_context ON questions(context_token,status)",
    "idx_contexts_record ON contexts(json_extract(data, '$.recordId'))",
    "idx_versions_question ON record_versions(json_extract(data, '$.questionId'))",
    "idx_answers_question ON answers(question_id)",
    "idx_material_references_tutorial ON material_references(tutorial_kind,tutorial_id,step_id)",
    "review_scope ON review_notes(record_id,comparison)",
    "source_record ON source_lookup(record_id)",
    "source_path ON source_lookup(path,fragment)",
    "source_location ON source_lookup(path,version,start_line,end_line)",
    "source_reference ON source_lookup(ref_record,ref_node)",
)
