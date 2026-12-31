package com.plainbrowser.engine.messages

/**
 * Every question that the queue and its rows ask the server, times every kind of answer, and what the row does then. `ServerRowsTests.everyAnswerDoesWhatTheTableSays` walks through each cell,
 * and afterwards the server answers whole: a row that waited, or a commit that is held, must then be done.
 *
 * An answer is whole or it is none. What is not known is never decided. Where a cell goes on without the answer, something else decides: a friend's key that the account's record does not explain is
 * compared again with the next record, and a chat needs no lists of members who signed nothing. The server gives the places of the queue without a hole; if one came, a queue that never goes on
 * would be worse than the row that is missing.
 *
 * - done: the row does what it is for.
 * - waits: the row stays in the queue, with all behind it, and nothing of it is stored or told.
 * - held: the commit is kept, the queue goes on, and nothing that is stored of the chat changes. Commits that end too early lead here too: what came of them is true, and the next try may bring the rest. When there is no chat yet, nothing of it shows.
 * - without: the row is decided without it, for good.
 * - dropped: there is no chat, and it is told that something was missing.
 * - request: the chat is there, and nobody has accepted it.
 * - passed: the drain goes past what is missing.
 * - `-`: such an answer has no form of this kind.
 *
 * short: only the first of what was asked for. hole: one between is missing. unreadable: one of it is no list or commit, for this version of Plain. refused: the server's own `not_found`. between: a
 * 404 or 403 of something on the way, and `device_required`. none: no network, a server that is not well, or an answer that is none.
 */
internal val ANSWERS = """
    question                              | whole   | short   | hole   | empty   | unreadable | refused | between | none
    the next page of the queue            | done    | done    | passed | without | waits      | waits   | waits   | waits
    an acknowledgement                    | done    | -       | -      | -       | without    | without | without | without
    the lists before a new one            | done    | waits   | waits  | waits   | without    | without | waits   | waits
    all lists, for one that does not fit  | done    | waits   | waits  | waits   | without    | without | waits   | waits
    all lists, for the account's record   | done    | without | without | without | without   | without | without | without
    the list of who signed in a gap       | done    | -       | -      | held    | held       | held    | waits   | waits
    the earlier lists of who made a chat  | done    | waits   | waits  | waits   | held       | held    | waits   | waits
    the list of who accepted              | done    | -       | -      | without | without    | without | waits   | waits
    the lists of a new chat's members     | done    | -       | -      | done    | done       | done    | done    | done
    the commits of a new chat             | done    | held    | waits  | held    | held       | dropped | waits   | waits
    the commits in a gap                  | done    | held    | waits  | held    | held       | held    | waits   | waits
    the commits after the row             | done    | held    | waits  | held    | held       | dropped  | waits   | waits
    the same, and somebody else is named  | done    | held    | waits  | held    | held       | dropped  | waits   | waits
    all commits, for ones that are broken | done    | held    | waits  | held    | held       | held    | waits   | waits
    a new chat                            | done    | request | -      | request | waits      | without | waits   | waits
    a chat that this account is back in   | done    | request | -      | request | waits      | request | waits   | waits
"""
