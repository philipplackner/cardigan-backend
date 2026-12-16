# Spec Delta

## ADDED Requirements

### Requirement: A full board embeds its cards
Every response with a full board SHALL carry, in each entry of `columns`, the field `cards` with all cards of that column in ascending position order, in the card representation of `cards`. A column without cards SHALL have an empty array. The board, its columns and its cards SHALL be read as one consistent snapshot.

#### Scenario: Board with cards
- **WHEN** a board has the cards A and B in `To do` and C in `Done`, and C has a description and a label
- **THEN** `GET /api/v1/boards/{boardId}` returns `To do` with A, B, `In progress` with `[]` and `Done` with C, and C carries its full description and label

#### Scenario: Order after a move
- **WHEN** a user moves B to position 0 of `To do` and then requests the board
- **THEN** `To do` holds B, A with the positions 0, 1

#### Scenario: New board
- **WHEN** a user creates a board
- **THEN** each of its three columns in the 201 body has `cards` `[]`

#### Scenario: Renamed board
- **WHEN** a user renames a board with cards
- **THEN** the 200 body's `columns` hold the same cards as before, with unchanged `updatedAt`

#### Scenario: Column responses have no cards
- **WHEN** a user creates, renames or moves a column in a board with cards
- **THEN** no column in the response has the field `cards`

#### Scenario: Card created while the board is read
- **WHEN** a card is created after a request has read the board row and before it reads the cards
- **THEN** the response shows the state before the create: the old `updatedAt` and no new card

### Requirement: Board list entries carry their card count
`cardCount` in a board list entry SHALL be the number of cards that currently exist in all columns of that board. The full board SHALL NOT have this field.

#### Scenario: Counts per board
- **WHEN** a user has one board with two cards in one column and one in another, and one board without cards
- **THEN** the list has `cardCount` `3` for the first board and `0` for the second

#### Scenario: Count follows deletes
- **WHEN** a board has cards in two columns, one card is deleted, and then the other column is deleted
- **THEN** `cardCount` is the number of cards that are left

#### Scenario: Moves keep the count
- **WHEN** a card is moved to another column of its board
- **THEN** the board's `cardCount` is unchanged

### Requirement: Board schemas with cards in the API document
The OpenAPI document SHALL describe the columns of a full board with a schema of their own that has the fields of a column plus `cards`. The column schema of the column endpoints SHALL stay without `cards`.

#### Scenario: Column schemas
- **WHEN** the snapshot is inspected
- **THEN** the items of the full board's `columns` have a schema with exactly `id`, `name`, `position`, `createdAt`, `updatedAt` and `cards`, all required and none nullable, whose `cards` items are the card schema, and the schema returned by `createColumn` has no `cards`

#### Scenario: Card count
- **WHEN** the board list item schema is inspected
- **THEN** it has the required integer property `cardCount`, and the full board schema has no `cardCount`

## MODIFIED Requirements

### Requirement: Board representations
A full board in a response SHALL have exactly the fields `id`, `name`, `key`, `createdAt`, `updatedAt` and `columns`, where `columns` holds all of the board's columns in ascending position order, in the column representation of `board-columns` plus the field `cards`. A board in the board list SHALL have exactly `id`, `name`, `key`, `cardCount`, `createdAt` and `updatedAt`. No field SHALL be nullable or absent.

#### Scenario: Full board body
- **WHEN** a board named `Roadmap` with the key `CRD` was created at `2026-11-15T09:15:30.123Z` and is returned by `GET /api/v1/boards/{boardId}`
- **THEN** the body has exactly `id` (a lowercase UUID), `name` `Roadmap`, `key` `CRD`, `createdAt` and `updatedAt` `2026-11-15T09:15:30.123Z`, and `columns`

#### Scenario: Board without columns
- **WHEN** a board whose columns were all deleted is returned
- **THEN** `columns` is an empty array

#### Scenario: List item has no columns
- **WHEN** a board is returned in the board list
- **THEN** its entry has exactly `id`, `name`, `key`, `cardCount`, `createdAt` and `updatedAt`
