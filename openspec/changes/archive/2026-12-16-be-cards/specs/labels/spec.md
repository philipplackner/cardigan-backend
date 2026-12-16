# Spec Delta

## ADDED Requirements

### Requirement: Deleting a label removes it from cards
Deleting a label SHALL remove it from every card that carries it. It SHALL set the `updatedAt` of each of those cards, and of each board that holds one of them, to one and the same time: the time of the request, read after the delete's last wait for a lock ended. Cards and boards without the label SHALL NOT change. The label, its attachments and the updated times SHALL change together or not at all.

#### Scenario: Label on cards of two boards
- **WHEN** `Bug` is on two cards of board X and one card of board Y, a third board Z has cards without it, and one minute after the last change the user deletes `Bug`
- **THEN** the response is 204, the three cards still exist without `Bug`, their `updatedAt` and those of X and Y are the time of the delete, and Z and all its cards are unchanged

#### Scenario: Other labels and cards stay
- **WHEN** a card carries `Bug` and `api`, another card of the same board carries only `api`, and `Bug` is deleted
- **THEN** the first card carries `api`, and the second card is unchanged, including its `updatedAt`

#### Scenario: Positions and numbers stay
- **WHEN** a label carried by some cards of a column is deleted
- **THEN** all cards of that column keep their `position` and `number`, and the next new card of the board gets the next number

#### Scenario: Unused label
- **WHEN** a label that no card carries is deleted
- **THEN** the response is 204, and no board's `updatedAt` changes

#### Scenario: Another user's label
- **WHEN** user B sends a DELETE for user A's label that is on a card
- **THEN** the response is 404 `NOT_FOUND`, the card still carries the label, and no `updatedAt` changes

#### Scenario: Failure during a label delete
- **WHEN** a label is on cards of two boards and storing the second board's updated time fails
- **THEN** the delete fails, the label still exists, and both boards and their cards are as before

### Requirement: Label edits leave cards and boards alone
Renaming or recoloring a label SHALL show in every card that carries it and SHALL NOT change the `updatedAt` of any card or board.

#### Scenario: Recolored label
- **WHEN** a label on a card is recolored from `RED` to `BLUE` one minute after the board's last change
- **THEN** the full board shows the card's label as `BLUE`, and the card's and the board's `updatedAt` are unchanged

### Requirement: A label delete and card changes at the same time
A label delete and simultaneous card changes SHALL end in a state that some order of the requests would produce. After a label delete has returned 204, no card SHALL carry the label. Such requests SHALL NOT fail because of a deadlock: each SHALL finish with its normal response, or fail only because one lock wait reached the configured lock timeout.

#### Scenario: Delete while the label is attached
- **WHEN** a label is deleted while a request attaches it to a card, and no lock wait reaches the timeout
- **THEN** the delete returns 204, and the result is one of exactly two: the update returned 200 and the card lost the label again with the delete's time as its and its board's `updatedAt`, or the update returned 404 and the card is unchanged

#### Scenario: Label removed while the delete waits
- **WHEN** a label delete waits for the only affected board, and the change it waits for replaces the labels of that board's only card with the label
- **THEN** both requests succeed, and the card's and the board's `updatedAt` are the time of the card change, not of the delete

#### Scenario: Two labels on the same boards
- **WHEN** two labels that are both on cards of the same two boards are deleted at the same time
- **THEN** both deletes return 204, and no card carries either label

#### Scenario: Board deleted at the same time
- **WHEN** a label is deleted while a board whose cards carry it is deleted
- **THEN** both requests return 204, and the label and the board are gone

### Requirement: A label delete waits for affected boards only for a limited time
A label delete SHALL wait for running changes on the boards whose cards carry the label, and for no other board. When a wait for one lock reaches the configured lock timeout, the delete SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing.

#### Scenario: Affected board stays locked
- **WHEN** a transaction holds the row lock of one of two affected boards longer than the configured lock timeout and the label is deleted
- **THEN** the delete fails, and the label, its attachments on both boards and all updated times are unchanged

#### Scenario: Unaffected board is locked
- **WHEN** a transaction holds the row lock of a board without the label
- **THEN** the label delete completes while that lock is still held

### Requirement: Waits for a label are bounded
A card update with a non-empty `labelIds`, a label update and a label delete SHALL wait for a running change of the same label, but not longer than the configured lock timeout. A label delete keeps its label locked while it waits for the affected boards, so a card update that names this label can wait even when its own board is free. A request that reaches the lock timeout SHALL fail with 500 `INTERNAL_ERROR` and SHALL change nothing.

#### Scenario: Label stays locked
- **WHEN** a transaction holds the row lock of a label longer than the configured lock timeout, and a request renames the label, deletes it or attaches it to a card
- **THEN** the request fails once the timeout has passed, and the label, the card and the board are unchanged

### Requirement: Card updates can share a label
Card updates that name the same label SHALL NOT wait for each other because of the label.

#### Scenario: Label shared by two card updates
- **WHEN** a card update that names a label is still running and a card on another board is updated with the same label
- **THEN** the second update completes without waiting for the first
