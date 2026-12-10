# Примеры Quill

Тестовая категория `things` — нейтральный словарь без Minecraft. Тесты регистрируют для неё схему (`key("name")`, `key("size", int)`, `key("lock", duration)`, `key("tags", list(text))`, `key("weights", map(formula))`, `key("on", handlers(TestEvents))`) и события `start`, `tick{every}`, `finish`.

| Файл | Что проверяет |
| --- | --- |
| `things/templates/base.yml` | `abstract`, `params`, `${…}` в строке и как целое значение |
| `things/templates/loud.yml` | второй шаблон для порядка `extends` |
| `things/box.yml` | наследование от двух шаблонов, суффиксы `+`, `-`, `!`, `~`, `"*1.5"`, слияние `on:` |
| `things/values.yml` | все типы значений из SPEC §4 |
| `packs/demo/` | префикс пака, приоритет, патч чужого файла |
