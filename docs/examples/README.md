# Quill examples

The test category `things` is a neutral vocabulary without Minecraft. The tests register for it a schema (`key("name")`, `key("size", int)`, `key("lock", duration)`, `key("tags", list(text))`, `key("weights", map(formula))`, `key("on", handlers(TestEvents))`) and the events `start`, `tick{every}`, `finish`.

| File | What it checks |
| --- | --- |
| `things/templates/base.yml` | `abstract`, `params`, `${…}` in a string and as a whole value |
| `things/templates/loud.yml` | a second template for the order of `extends` |
| `things/box.yml` | inheritance from two templates, the suffixes `+`, `-`, `!`, `~`, `"*1.5"`, merging of `on:` |
| `things/values.yml` | all value types from SPEC §4 |
| `packs/demo/` | pack prefix, priority, a patch of a file of another pack |
