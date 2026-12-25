# Changelog

All notable changes to the LiftedSync backend are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.0.1]

### ADDED
- "move room to current url"-feature

## [1.0.0]

### CHANGED
- added `RoomRepository` as in-memory storage for rooms
- Layering is now `endpoint → service → repository`. `RoomService` keeps the business rules and delegates storage to `RoomRepository`
- Production and local development now use separate config files (`configuration/application.yaml` for local)