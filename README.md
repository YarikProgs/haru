# Haru

Haru — язык диалогов и библиотека для Java 21. В файле `.haru` сценарист пишет реплики, условия и переходы. Приложение передаёт состояние игры, показывает текст и решает, когда продолжить разговор. Компилятор собирает переводимые строки в отдельный JSON.

```haru
let keeper = 'Смотритель'
let platform = 3

keeper, "Последний поезд уходит с платформы <b>{platform}</b>."
"Где-то за стеной пробили часы.",
keeper, "Если побежите, ещё успеете."
```

Формат реплик задаёт приложение. В этом примере для реплик смотрителя оно получает имя и текст, а для реплики рассказчика — только текст. Запятая после `"Где-то за стеной пробили часы."` обозначает реплику с одним аргументом.

[Компилятор](#компилятор) · [Язык диалогов](#язык-диалогов) · [Подключение к Java](#подключение-к-java) · [Своя система диалогов](#своя-система-диалогов) · [Переводы](#переводы) · [VS Code](#vs-code) · [Руководство для агента](docs/haru-agent.md)

## Компилятор

Сохраните первый пример как `station.haru`. Из корня репозитория выполните команды с JDK 21. В Windows используйте `gradlew.bat`.

```sh
./gradlew :shadowJar
java -jar build/libs/haru-1.0.3-cli.jar -p station.haru
```

Если используете готовый CLI из [GitHub Releases](https://github.com/YarikProgs/haru/releases), подставьте имя скачанного JAR. При успешной компиляции рядом со сценарием появятся два файла.

| Файл | Содержимое |
| --- | --- |
| `station.haruc` | Инструкции, литералы, экспорты и таблицы переменных и функций |
| `station.tr.json` | Исходные тексты, переводы и архив удалённых фраз |

| Ключ | Действие |
| --- | --- |
| `-p`, `--show-program` | Показать инструкции и таблицы программы |
| `-f`, `--force` | Заново скомпилировать исходник, даже если бинарный файл актуален |
| `-o`, `--output` | Указать путь к бинарному файлу |
| `-t`, `--translation` | Указать JSON, из которого читаются переводы и в который записывается результат |

Пути к исходнику, JSON и бинарнику должны указывать на разные файлы. Для бинарного формата действует одинаковый лимит при чтении и записи — до 4096 элементов в каждой таблице или массиве, включая массив инструкций, и до 4096 байт UTF-8 на строку в бинарнике. При превышении лимита CLI оставит прежние файлы без изменений.

CLI компилирует сценарий без запуска. Он проверяет вызовы функций с пустым реестром, поэтому для `whistle()` выдаст `Unknown function`. Для регистрации функций и проигрывания диалога используйте [Java API](#своя-система-диалогов).

## Язык диалогов

В этом примере дежурный отвечает по-разному в зависимости от времени до отправления. Значение `minutes` передаёт приложение.

```haru
export priority = 10
extern minutes
let guard = 'Дежурный'

if minutes <= 0 {
    guard, "Поезд уже ушёл."
    end.
} elif minutes < 5 {
    do hurry
} else {
    guard, "Касса ещё открыта."
}

parallel {
    guard, "Билеты приготовьте!"
    'Проводница', "Проходим в вагон!"
}

hurry {
    guard, "До отправления всего {minutes} мин."
    guard, "Через мост быстрее."
}
```

- **Реплики.** `guard, "Билеты!"` передаёт два значения. Для реплики рассказчика оставьте запятую в конце, как в `"Стемнело.",`. Без неё компилятор выдаст предупреждение, а плеер пропустит реплику.
- **Строки.** `'guard'` — обычный литерал, удобный для ключей и идентификаторов. `"Билеты!"` — переводимый текст. В нём работают подстановки `{minutes}`, парные теги `<b>текст</b>` и одиночные теги с аргументами вроде `<icon train/>`. Значение тегов задаёт ваш рендерер. Для буквальных `{` и `<` используйте `\{` и `\<`.
- **Данные.** `let` инициализирует переменную, `extern a, b` объявляет входные данные, `export` сохраняет литерал в `CompiledProgram.exports()` для приложения. Экспорт сам по себе переменную в сценарии не создаёт. Объявления пишутся на верхнем уровне. Повторного присваивания через `=` в языке нет.
- **Условия.** Ноль и `null` считаются ложью. `true` и `false` соответствуют числам 1 и 0. Операторы `and` (`&&`) и `or` (`||`) возвращают 0 или 1 и вычисляют правую часть только при необходимости.
- **Подстановки.** Внутри фигурных скобок укажите имя уже объявленной переменной. Компилятор отклонит самоссылку `let a = "{a}"` и ссылку на переменную, объявленную ниже. Для именованного блока объявите переменные до определения блока и до первого вызова через `do`. Для вычислений сначала напишите, например, `let seconds = minutes * 60`, затем используйте `{seconds}`.
- **Блоки.** `do hurry` вызывает именованный блок и возвращает управление на следующую инструкцию. Блок можно определить ниже места вызова. `end.` с точкой завершает весь диалог, в том числе из блока. В конце основной части выполнение завершается автоматически.
- **Одновременные реплики.** В блоке `parallel` несколько персонажей говорят одновременно. Плеер передаёт все реплики одним вызовом `onMultipleLines` в порядке записи. У каждой реплики может быть своё число аргументов.
- **Оформление.** Комментарии начинаются с `#`, `//` или заключаются в `/* … */`. В конце большинства инструкций достаточно переноса строки. Ставьте `;` явно, если за инструкцией на той же строке идёт `}`. После `end.` разделитель не нужен.

## Подключение к Java

Опубликуйте библиотеку в локальный Maven-репозиторий из корня Haru.

```sh
./gradlew :publishToMavenLocal
```

В приложении с плагином `java` подключите Haru через `build.gradle.kts`.

```kotlin
repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation("net.aros:haru:1.0.3")
}

java.toolchain.languageVersion = JavaLanguageVersion.of(21)
```

Здесь `1.0.3` — версия по умолчанию в [build.gradle.kts](build.gradle.kts). Если при публикации задано `-PreleaseVersion=...`, укажите эту же версию в приложении. Для библиотеки используйте обычный артефакт `haru`. Вариант с суффиксом `-cli.jar` содержит зависимости и точку входа компилятора.

## Своя система диалогов

На платформе дежурный объявляет об отправлении поезда. Проводница и опоздавший пассажир говорят одновременно. В игре можно показать обе реплики над персонажами, а в консоли выведем их одной строкой.

Сохраните сценарий в файле `departure.haru`.

```haru
extern minutes
let guard = 'Дежурный'

guard, "До отправления <b>{minutes}</b> мин.<br/>Посадка заканчивается."
parallel {
    'Проводница', "Заходите скорее!"
    'Пассажир', "Подождите меня!"
}

whistle()
guard, "Поезд отправляется."
```

Сохраните `Demo.java` рядом с `departure.haru`. Класс `Player` выводит реплики, `Renderer` обрабатывает теги, а `main` регистрирует функцию `whistle`.

```java
import net.aros.haru.Haru;
import net.aros.haru.ast.TextPart;
import net.aros.haru.diagnostic.DiagnosticCollector;
import net.aros.haru.diagnostic.DiagnosticRenderer;
import net.aros.haru.link.LinkedProgram;
import net.aros.haru.runtime.*;
import net.aros.haru.value.Value;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

public class Demo {
    static class Renderer extends AbstractTextRenderer {
        Renderer(AbstractDialoguePlayer player, String locale) {
            super(player, locale);
        }

        @Override
        protected void renderTagged(String tag, List<String> args, TextPart inner,
                                    StringBuilder out) throws DialogueException {
            if (tag.equals("b")) out.append("**");
            visit(inner);
            if (tag.equals("b")) out.append("**");
        }

        @Override
        protected void renderTag(String tag, List<String> args, StringBuilder out) {
            if (tag.equals("br")) out.append('\n');
        }
    }

    static class Player extends AbstractDialoguePlayer {
        Player(LinkedProgram program) throws DialogueException {
            super(program, Map.of("minutes", Value.number(3)),
                  Renderer::new, FuzzyPolicy.USE_ORIGINAL);
        }

        private String formatLine(Value[] args) throws DialogueException {
            return renderValue(args[0], "ru") + ": " + renderValue(args[1], "ru");
        }

        @Override
        public void onSingleLine(Value[] args) throws DialogueException {
            System.out.println(formatLine(args));
            resume();
        }

        @Override
        public void onMultipleLines(Value[][] lines) throws DialogueException {
            var group = new StringJoiner(" | ");
            for (var line : lines) {
                group.add(formatLine(line));
            }
            System.out.println(group);
            resume();
        }
    }

    public static void main(String[] args) throws Exception {
        var path = Path.of("departure.haru");
        var source = Files.readString(path);
        var diagnostics = new DiagnosticCollector();
        var linked = Haru.compile(source, diagnostics, null, null)
            .flatMap(program -> Haru.link(program, diagnostics, linker ->
                linker.define("whistle", (player, values) -> {
                    System.out.println("[Гудок]");
                    return Value.nullValue();
                })));

        System.err.print(DiagnosticRenderer.render(diagnostics.diagnostics(), path, source));
        if (linked.isEmpty()) return;

        var player = new Player(linked.get());
        while (!player.isDone() && !player.isSuspended()) {
            player.update();
        }
    }
}
```

Запустите пример из каталога с обоими файлами. Команда ниже предполагает, что это корень Haru и вы уже выполнили `./gradlew :shadowJar`.

```sh
java -cp build/libs/haru-1.0.3-cli.jar Demo.java
```

В консоли реплики из одного блока `parallel` разделены символом `|`.

```text
Дежурный: До отправления **3** мин.
Посадка заканчивается.
Проводница: Заходите скорее! | Пассажир: Подождите меня!
[Гудок]
Дежурный: Поезд отправляется.
```

### Как связаны сценарий и Java

1. `Haru.compile` разбирает исходник и возвращает `Optional<CompiledProgram>`. Третий аргумент нужен инструментам редактора, четвёртый — для [переноса переводов](#переводы).
2. `Haru.link` связывает имена функций с реализациями. Функция без результата возвращает `Value.nullValue()`. Если компиляция или связывание завершились ошибкой, `Optional` будет пустым, а подробности останутся в `DiagnosticCollector`.
3. Конструктор `Player` передаёт значение `3` для переменной `minutes`, объявленной в сценарии через `extern`.
4. `renderValue` превращает ссылку на строку в текст. Для переводимой реплики он выбирает локаль и вызывает рендерер. Внутри парного тега `visit(inner)` обрабатывает вложенные теги и подстановки.

Если игроку нужно выбрать ответ, реализуйте в приложении свою функцию, например `chooseReply()`, и зарегистрируйте её через `linker.define`. Сценарий может использовать возвращённый номер ответа в условии `if chooseReply() == 1 { … }`.

### Как встроить в игровой цикл

Один вызов `update()` исполняет **одну инструкцию**. Перед вызовом `onSingleLine` или `onMultipleLines` плеер уже стоит на паузе. В консольном примере обработчик сразу вызывает `resume()` после вывода. В игре покажите все реплики из `parallel` в одном кадре и вызовите `resume()` один раз, когда вся группа закончит говорить.

```java
// Вызывается каждый кадр. Лимит в 256 инструкций выбран приложением.
for (int i = 0; i < 256 && !player.isDone() && !player.isSuspended(); i++) {
    player.update();
}
```

Во время паузы `update()` ничего не делает, поэтому цикл должен проверять и `isSuspended()`. Для нового разговора создавайте новый экземпляр плеера. Одну и ту же `LinkedProgram` можно использовать повторно, если функции не хранят состояние отдельного разговора.

## Переводы

Вернёмся к `station.haru` из [первого примера](#компилятор). В первой записи `station.tr.json` добавьте английский перевод в `translations`.

**Haru доверяет порядку `entries` в `.tr.json`.** Бинарник обращается к текстам по индексу. Если переставить записи, плеер может показать чужую реплику даже при актуальном кэше. Редактируйте только `translations`, сохраняя порядок и повторы.

```json
{
  "original": "Последний поезд уходит с платформы <b>{platform}</b>.",
  "translations": {
    "en": "The last train leaves from platform <b>{platform}</b>."
  }
}
```

После загрузки обновлённого JSON вызов `renderValue(value, "en")` для этой реплики подставит значение `platform` в английский текст. Ключ локали должен совпасть точно. Если перевода нет, Haru покажет оригинал.

При повторной компиляции CLI читает старый JSON и обновляет его. Каждое вхождение фразы получает свою запись. Совпавшие тексты сохраняют переводы. Похожие фразы с той же структурой тегов и подстановок могут унаследовать перевод с пометкой `fuzzy`. Удалённые фразы с переводами попадают в `removed` и могут восстановиться при возвращении в сценарий.

```json
{ "value": "The last train leaves from platform <b>{platform}</b>.", "fuzzy": true }
```

Так выглядит значение ключа `en`, требующее проверки. `FuzzyPolicy.USE_ORIGINAL` покажет оригинал, а `USE_FUZZY` — этот перевод. После проверки замените объект обычной строкой.

В Java за чтение и сохранение отвечает `net.aros.haru.translation.io.TranslationFileIO`. Передайте предыдущий файл четвёртым аргументом `Haru.compile` или `null`, если переводов ещё нет. Этот фрагмент сохраняет обновлённый JSON отдельно для проверки.

```java
var diagnostics = new DiagnosticCollector();
try (var input = Files.newInputStream(Path.of("station.tr.json"))) {
    var previous = TranslationFileIO.importFile(input).orElseThrow();
    var compiled = Haru.compile(Files.readString(Path.of("station.haru")),
                                diagnostics, null, previous).orElseThrow();
    try (var output = Files.newOutputStream(Path.of("station.updated.tr.json"))) {
        TranslationFileIO.exportFile(compiled.translationFile(), output);
    }
}
```

Храните `.tr.json` под контролем версий. При пустом файле или некорректном JSON метод `importFile` выбрасывает `JsonParseException`. CLI завершится с ошибкой и оставит оба файла без изменений, даже с флагом `-f`.

## VS Code

Расширение для `.haru` добавляет подсветку синтаксиса, диагностику, подсветку вхождений и переименование идентификаторов в документе. Установите `.vsix` из [релиза](https://github.com/YarikProgs/haru/releases) через **Extensions → Install from VSIX…**. Для запуска языкового сервера нужна Java 21. Если команда `java` указывает на другую версию, задайте путь к исполняемому файлу в `haru.javaPath`.

## Сборка и тесты

```sh
./gradlew test :jar :sourcesJar :shadowJar
```

Команда запускает тесты библиотеки и языкового сервера. JAR библиотеки, исходники и CLI появятся в `build/libs/`.

Для сборки расширения нужны Node.js и npm. Задача `copyToExt` помещает языковой сервер в каталог расширения.

```sh
./gradlew :haru-language-server:copyToExt
cd vscode-extension
npm ci
npm run compile
npm run package
```

[Лицензия MIT](LICENSE.txt)
