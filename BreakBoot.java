import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class BreakBoot {
    record Rule(String name, String find, String replace) {}
    record Bug(Rule rule, Path file, int at) {}

    static final List<Rule> RULES = List.of(
            new Rule("missing @Service", "@Service\\b", ""),
            new Rule("singular URL", "(Mapping\\(\"/[^\"]*)s([/\"])", "$1$2"),
            new Rule("off by one", ">=", ">"),
            new Rule("off by one", "<=", "<"),
            new Rule("AND became OR", "&&", "||"),
            new Rule("wrong math", " \\* ", " + "),
            new Rule("== on objects", "(?<![!\\w.)])([\\w.]+(?:\\(\\))?)\\.equals\\(([\\w.]+(?:\\(\\))?)\\)", "$1 == $2"),
            new Rule("min became max", "Math\\.min", "Math.max"),
            new Rule("limit became skip", "\\.limit\\(", ".skip("),
            new Rule("flipped check", "==", "!="),
            new Rule("missing @RestController", "@RestController\\b", ""),
            new Rule("missing @PathVariable", "@PathVariable(\\([^)]*\\))?[ \\t]*", ""),
            new Rule("missing @RequestBody", "@RequestBody\\b[ \\t]*", ""),
            new Rule("missing @Repository", "@Repository\\b", ""),
            new Rule("missing @Entity", "@Entity\\b", ""),
            new Rule("missing @Transactional", "@Transactional\\b", ""),
            new Rule("wrong boolean", "return true;", "return false;"),
            new Rule("skipped result", "\\.findFirst\\(\\)", ".skip(1).findFirst()"));

    static final String REPO = "https://github.com/SeannyBoyyy/breakboot";

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("stats")) {
            stats();
            return;
        }
        if (args.length == 1 && args[0].equals("daily")) {
            start(Path.of("demo").toAbsolutePath(), LocalDate.now(ZoneOffset.UTC).toString());
            return;
        }
        if (args.length == 2) {
            Path dir = Path.of(args[1]).toAbsolutePath().normalize();
            switch (args[0]) {
                case "scan" -> { scan(dir); return; }
                case "start" -> { start(dir, ""); return; }
                case "check" -> { check(dir); return; }
                case "giveup" -> { giveUp(dir); return; }
                case "hint" -> { hint(dir); return; }
            }
        }
        System.out.println("Usage: java BreakBoot.java scan|start|check|hint|giveup <folder>, or daily|stats");
    }

    static boolean isProject(Path dir) throws IOException {
        if ((maven(dir) || Files.exists(dir.resolve("build.gradle")) || Files.exists(dir.resolve("build.gradle.kts")))
                && Files.isDirectory(dir.resolve("src/main/java"))) return true;
        System.out.println("Needs a Maven or Gradle project with src/main/java: " + dir);
        if (pomHas(dir, "<module>")) {
            System.out.println("Multi-module project? Run mvn install -DskipTests, then pick one module folder.");
        }
        return false;
    }

    static List<Path> sources(Path dir) throws IOException {
        try (var files = Files.walk(dir.resolve("src/main/java"))) {
            return files.filter(f -> f.toString().endsWith(".java")).sorted().toList();
        }
    }

    static void start(Path original, String daily) throws Exception {
        if (!isProject(original)) return;
        Path broken = original.resolveSibling(original.getFileName() + "-broken");
        for (int n = 2; Files.exists(broken); n++) {
            broken = original.resolveSibling(original.getFileName() + "-broken-" + n);
        }
        System.out.println("Setting up. The first run can take a few minutes...");
        copy(original, broken);
        long began = System.currentTimeMillis();
        if (test(broken, 900) != 0) {
            summary(broken);
            System.out.println("Tests must pass first (check that the build works). Delete " + broken + " and try again.");
            return;
        }
        // a bug may slow the tests down, but an endless loop gets stopped
        long limit = 60 + 3 * (System.currentTimeMillis() - began) / 1000;
        List<Bug> bugs = new ArrayList<>();
        for (Path file : sources(broken)) bugs.addAll(find(file, Files.readString(file)));
        List<Bug> queue = order(bugs, daily);
        if (daily.isEmpty()) { // no repeats: bugs you have not had come first
            List<String> had = scores().stream().filter(score -> score.length > 2).map(score -> score[2]).toList();
            Path root = broken;
            queue.sort(Comparator.comparing(bug -> Collections.frequency(had, id(root, bug))));
        }
        for (Bug bug : queue) {
            String code = Files.readString(bug.file());
            var time = Files.getLastModifiedTime(bug.file());
            String planted = apply(bug.rule(), code, bug.at());
            Files.writeString(bug.file(), planted);
            Files.setLastModifiedTime(bug.file(), time); // no "last edited" giveaway
            int result = test(broken, limit);
            // keep only bugs that the tests catch; a compile error or a hang is no puzzle
            if (result != 0 && result != HUNG && testsFailed(broken)) {
                save(broken, original, bug, daily, changedLines(code, planted), limit);
                Files.deleteIfExists(broken.resolve(LOG));
                System.out.println("Bug planted. Fix it in " + broken + ". The clock is running.");
                System.out.println("Then run: java BreakBoot.java check " + (Path.of("").toAbsolutePath()
                        .equals(broken.getParent()) ? broken.getFileName() : "\"" + broken + "\""));
                return;
            }
            Files.writeString(bug.file(), code);
            Files.setLastModifiedTime(bug.file(), time);
        }
        System.out.println("Could not plant a bug that your tests catch.");
    }

    // Blanks out comments (and quoted text), keeping the length, so no bug lands where it cannot matter
    static String mask(String code, boolean quotes) {
        char[] out = code.toCharArray();
        int i = 0;
        while (i < out.length) {
            String end = code.startsWith("//", i) ? "\n" : code.startsWith("/*", i) ? "*/"
                    : code.startsWith("\"\"\"", i) ? "\"\"\"" : out[i] == '"' ? "\"" : out[i] == '\'' ? "'" : null;
            if (end == null) {
                i++;
                continue;
            }
            boolean comment = out[i] == '/';
            int stop = i + (comment ? 2 : end.length());
            while (stop < out.length && !code.startsWith(end, stop)) {
                stop += !comment && out[stop] == '\\' ? 2 : 1; // an escaped quote does not close
            }
            stop = Math.min(out.length, end.equals("\n") ? stop : stop + end.length());
            for (int k = i; k < stop && (comment || quotes); k++) {
                if (out[k] != '\n') out[k] = ' ';
            }
            i = stop;
        }
        return new String(out);
    }

    static List<Bug> find(Path file, String code) {
        String noComments = mask(code, false), bare = mask(code, true);
        List<Bug> bugs = new ArrayList<>();
        for (Rule rule : RULES) {
            String text = rule.name().equals("singular URL") ? noComments : bare;
            for (var m = Pattern.compile(rule.find()).matcher(text); m.find(); ) {
                bugs.add(new Bug(rule, file, m.start()));
            }
        }
        return bugs;
    }

    // Bug types take turns, so a type with many spots cannot take over
    static List<Bug> order(List<Bug> bugs, String daily) {
        var random = daily.isEmpty() ? new Random() : new Random(42); // 42: same order for everyone
        List<List<Bug>> types = new ArrayList<>(bugs.stream().collect(Collectors.groupingBy(
                bug -> bug.rule().name(), TreeMap::new, Collectors.toCollection(ArrayList::new))).values());
        Collections.shuffle(types, random);
        types.forEach(spots -> Collections.shuffle(spots, random));
        if (daily.isEmpty() || bugs.isEmpty()) return takeTurns(types, bugs.size());
        // a daily cycle has at most 3 spots of each type; the next cycle moves on to other spots
        long day = LocalDate.parse(daily).toEpochDay();
        int cycle = takeTurns(types, 3).size();
        for (var spots : types) {
            if (spots.size() > 3) Collections.rotate(spots, -(int) (day / cycle * 3 % spots.size()));
        }
        var order = takeTurns(types, bugs.size());
        Collections.rotate(order.subList(0, cycle), -(int) (day % cycle));
        return order;
    }

    static List<Bug> takeTurns(List<List<Bug>> types, int rounds) {
        List<Bug> order = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            for (var spots : types) {
                if (i < spots.size()) order.add(spots.get(i));
            }
        }
        return order;
    }

    static String apply(Rule rule, String code, int at) {
        String result = code.substring(0, at) + code.substring(at).replaceFirst(rule.find(), rule.replace());
        if (rule.name().startsWith("missing @")) {
            String name = rule.name().substring("missing @".length());
            if (!mask(result, true).contains("@" + name)) { // no unused import to give it away
                result = result.replaceFirst("(?m)^import [\\w.]+\\." + name + ";", "");
            }
        }
        return result;
    }

    static void check(Path dir) throws Exception {
        Properties state = state(dir);
        long seconds = (System.currentTimeMillis() - Long.parseLong(state.getProperty("start"))) / 1000;
        long limit = Long.parseLong(state.getProperty("limit", "600"));
        int result = test(dir, limit);
        if (result == HUNG) {
            System.out.println("Still broken: the tests ran longer than " + limit + " s (endless loop?).");
            return;
        }
        if (result != 0) {
            System.out.println("Still broken:");
            summary(dir);
            return;
        }
        List<String> changed = changed(dir, state);
        if (!changed.isEmpty()) {
            System.out.println("The tests pass, but you changed " + String.join(", ", changed) + ".");
            System.out.println("Undo that (originals are in " + state.getProperty("from") + ") and run check again.");
            return;
        }
        System.out.println("Fixed! The bug was: " + state.getProperty("bug"));
        if (state.getProperty("done") != null) return; // already scored, or gave up
        state.setProperty("done", "true");
        store(dir, state);
        String daily = state.getProperty("daily", "");
        if (!daily.isEmpty() && played(daily)) {
            System.out.println("You already finished this daily, so it does not count again.");
            return;
        }
        addScore(daily, String.valueOf(seconds), state.getProperty("id", ""));
        String share = (daily.isEmpty() ? "BreakBoot" : "BreakBoot Daily " + daily)
                + " | " + seconds / 60 + "m " + seconds % 60 + "s"
                + " | " + (state.getProperty("hint") == null ? "no hint" : "with hint");
        if (!daily.isEmpty()) share += " | streak " + streak(LocalDate.parse(daily));
        System.out.println("Share it:");
        System.out.println(share);
        System.out.println(REPO);
    }

    // a fix never needs to touch the tests or the build file
    static List<Path> judges(Path dir) throws IOException {
        List<Path> files = new ArrayList<>();
        for (String name : List.of("pom.xml", "build.gradle", "build.gradle.kts")) {
            if (Files.exists(dir.resolve(name))) files.add(dir.resolve(name));
        }
        if (Files.isDirectory(dir.resolve("src/test"))) {
            try (var walk = Files.walk(dir.resolve("src/test"))) {
                walk.filter(f -> f.toString().endsWith(".java") || f.toString().endsWith(".kt")).forEach(files::add);
            }
        }
        return files;
    }

    // ignores line endings and a final newline, which an editor may change on save
    static String fingerprint(Path file) throws IOException {
        if (!Files.exists(file)) return "deleted";
        String text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
        return String.valueOf(text.replace("\r", "").strip().hashCode());
    }

    static List<String> changed(Path dir, Properties state) throws IOException {
        List<String> changed = new ArrayList<>();
        for (String key : state.stringPropertyNames()) {
            if (!key.startsWith("keep:")) continue;
            String file = key.substring("keep:".length());
            if (!fingerprint(dir.resolve(file)).equals(state.getProperty(key))) changed.add(file);
        }
        Collections.sort(changed);
        return changed;
    }

    static void hint(Path dir) throws IOException {
        Properties state = state(dir);
        state.setProperty("hint", "true");
        store(dir, state);
        System.out.println("Look in " + state.getProperty("file"));
    }

    static final Path SCORES = Path.of("breakboot-scores.csv");

    static String id(Path project, Bug bug) {
        return (bug.rule().name() + " " + project.relativize(bug.file()) + ":" + bug.at()).replace(',', ';');
    }

    static void addScore(String daily, String time, String bug) throws IOException {
        Files.writeString(SCORES, daily + "," + time + "," + bug + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    static List<String[]> scores() throws IOException {
        if (!Files.exists(SCORES)) return List.of();
        return Files.readAllLines(SCORES).stream().map(line -> line.split(",")).toList();
    }

    static List<String[]> solved() throws IOException {
        return scores().stream().filter(score -> !score[1].equals("gaveup")).toList();
    }

    // a daily counts once: the first time you solve it or give up
    static boolean played(String daily) throws IOException {
        return scores().stream().anyMatch(score -> score[0].equals(daily));
    }

    static int streak(LocalDate day) throws IOException {
        List<String> days = solved().stream().map(score -> score[0]).toList();
        int n = 0;
        while (days.contains(day.minusDays(n).toString())) n++;
        return n;
    }

    static void stats() throws IOException {
        var all = solved();
        System.out.println("Solved: " + all.size());
        all.stream().mapToLong(score -> Long.parseLong(score[1])).min().ifPresent(
                best -> System.out.println("Best time: " + best / 60 + "m " + best % 60 + "s"));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        System.out.println("Daily streak: " + Math.max(streak(today), streak(today.minusDays(1))));
    }

    static void giveUp(Path dir) throws IOException {
        Properties state = state(dir);
        String daily = state.getProperty("daily", "");
        if (state.getProperty("done") == null) {
            state.setProperty("done", "true");
            store(dir, state);
            if (daily.isEmpty() || !played(daily)) addScore(daily, "gaveup", state.getProperty("id", ""));
        }
        String file = state.getProperty("file");
        System.out.println("Bug: " + state.getProperty("bug") + " in " + file);
        String from = state.getProperty("from");
        if (from == null || !Files.exists(Path.of(from, file))) {
            System.out.println("Compare that file with your original project.");
            return;
        }
        List<String> good = Files.readAllLines(Path.of(from, file));
        for (String number : state.getProperty("lines", "").split(",")) {
            int n = number.isEmpty() ? 0 : Integer.parseInt(number);
            if (n > 0 && n <= good.size()) System.out.println("Line " + n + " should be: " + good.get(n - 1).strip());
        }
    }

    // rules do not add or remove lines, so line numbers match
    static String changedLines(String good, String bad) {
        List<String> a = good.lines().toList(), b = bad.lines().toList();
        return IntStream.range(0, Math.min(a.size(), b.size())).filter(i -> !a.get(i).equals(b.get(i)))
                .limit(a.size() == b.size() ? a.size() : 1) // an annotation split over lines is the exception
                .mapToObj(i -> String.valueOf(i + 1)).collect(Collectors.joining(","));
    }

    static final String LOG = "breakboot.log";

    // Show only what went wrong; everything else stays in the log file
    static void summary(Path dir) throws IOException {
        List<String> lines = new String(Files.readAllBytes(dir.resolve(LOG))).lines().toList();
        // compile errors: "X.java:[3,1] ..." in Maven, "X.java:3: error: ..." in Gradle
        List<String> failed = lines.stream()
                .filter(l -> l.startsWith("[ERROR] ") && l.contains(".java:[")
                        || l.contains(".java:") && l.contains(": error: ")).toList();
        if (failed.isEmpty()) { // failing tests
            failed = lines.stream()
                    .filter(l -> l.startsWith("[ERROR]   ") || l.endsWith(" FAILED") && !l.startsWith("> ")).toList();
        }
        if (failed.isEmpty()) {
            failed = lines.stream().filter(l -> l.startsWith("[ERROR]")).toList();
        }
        if (failed.isEmpty()) { // unknown output: show the end of the log
            failed = lines.subList(Math.max(0, lines.size() - 10), lines.size());
        }
        failed.stream()
                .map(l -> l.strip().replaceFirst(" for \\[\\w*MergedContextConfiguration.*", "")) // Spring's config dump
                .distinct().limit(10).forEach(System.out::println);
        System.out.println("Full log: " + dir.resolve(LOG));
    }

    // ---- scan: do your tests notice when a Spring protection is deleted? ----

    // annotations that fail silently when they go missing: security, input checks, transactions
    static final String PROTECTIONS = "PreAuthorize|PostAuthorize|Secured|RolesAllowed|Valid|Validated|Transactional";
    // only counted in files that use Bean Validation, as other libraries have a @NotNull too
    static final String CONSTRAINTS = "|NotNull|NotBlank|NotEmpty|Size|Min|Max|DecimalMin|DecimalMax|Digits"
            + "|Positive|PositiveOrZero|Negative|NegativeOrZero|Email|Pattern|Past|Future|AssertTrue|AssertFalse";
    // access rules in a SecurityFilterChain
    static final Pattern URL_RULE = Pattern.compile(
            "\\.(hasRole|hasAnyRole|hasAuthority|hasAnyAuthority|authenticated|fullyAuthenticated|denyAll)(?=\\s*\\()");

    record Guard(String name, Path file, int from, int to, String without) {}

    static List<Guard> guards(Path file, String code) {
        String bare = mask(code, true);
        boolean validation = bare.contains("jakarta.validation") || bare.contains("javax.validation");
        var annotation = Pattern.compile("@(?:[\\w.]+\\.)?(" + PROTECTIONS + (validation ? CONSTRAINTS : "") + ")\\b");
        List<Guard> guards = new ArrayList<>();
        for (var m = annotation.matcher(bare); m.find(); ) {
            int to = closing(bare, m.end());
            // a read-only transaction is about speed, so no test is expected to notice it
            if (code.substring(m.end(), to).matches("(?s).*\\breadOnly\\s*=\\s*true.*")) continue;
            guards.add(new Guard("@" + m.group(1), file, m.start(), to, ""));
        }
        for (var m = URL_RULE.matcher(bare); m.find(); ) {
            if (!followsMatcher(bare, m.start())) continue;
            guards.add(new Guard("." + m.group(1) + "()", file, m.start(), closing(bare, m.end()), ".permitAll()"));
        }
        return guards;
    }

    // an access rule comes after requestMatchers(...) or anyRequest(); user.hasRole(...) is something else
    static boolean followsMatcher(String bare, int dot) {
        int i = bare.substring(0, dot).stripTrailing().length() - 1;
        if (i < 0 || bare.charAt(i) != ')') return false;
        for (int depth = 0; i > 0; i--) {
            if (bare.charAt(i) == ')') depth++;
            else if (bare.charAt(i) == '(' && --depth == 0) break;
        }
        return bare.substring(0, i).stripTrailing().matches("(?s).*([Mm]atchers|anyRequest|anyExchange)");
    }

    // where the "(...)" after a name ends, or the end of the name if there is none
    static int closing(String bare, int from) {
        int i = from;
        while (i < bare.length() && Character.isWhitespace(bare.charAt(i))) i++;
        if (i == bare.length() || bare.charAt(i) != '(') return from;
        for (int depth = 0; i < bare.length(); i++) {
            if (bare.charAt(i) == '(') depth++;
            else if (bare.charAt(i) == ')' && --depth == 0) return i + 1;
        }
        return from;
    }

    static final List<String> KINDS = List.of("Security", "Validation", "Transactions");

    static String kind(Guard guard) {
        if (guard.name().equals("@Transactional")) return "Transactions";
        return guard.name().matches("@(PreAuthorize|PostAuthorize|Secured|RolesAllowed)|\\..*") ? "Security" : "Validation";
    }

    // takes the rule out, keeping the line count so line numbers stay true
    static String remove(String code, Guard guard) {
        return code.substring(0, guard.from()) + guard.without()
                + code.substring(guard.from(), guard.to()).replaceAll("[^\n]", "") + code.substring(guard.to());
    }

    static void scan(Path project) throws Exception {
        if (!isProject(project)) System.exit(1);
        List<Guard> guards = new ArrayList<>();
        for (Path file : sources(project)) guards.addAll(guards(file, Files.readString(file)));
        if (guards.isEmpty()) {
            System.out.println("Nothing to scan: no security, validation or transaction rules in src/main/java.");
            return;
        }
        guards.sort(Comparator.comparingInt(guard -> KINDS.indexOf(kind(guard)))); // security first
        Path copy = project.resolveSibling(project.getFileName() + "-scan");
        for (int n = 2; Files.exists(copy); n++) copy = project.resolveSibling(project.getFileName() + "-scan-" + n);
        copy(project, copy);
        System.out.println("Found " + guards.size() + " rules. First, your tests as they are...");
        long began = System.currentTimeMillis();
        if (test(copy, 900) != 0) {
            summary(copy);
            System.out.println("Tests must pass before a scan. Fix that, delete " + copy + " and try again.");
            System.exit(1);
        }
        long limit = 60 + 3 * (System.currentTimeMillis() - began) / 1000;
        if (!Files.exists(copy.resolve("target/surefire-reports")) && !Files.exists(copy.resolve("target/failsafe-reports"))
                && !Files.exists(copy.resolve("build/test-results"))) {
            delete(copy);
            System.out.println("No tests ran, so a scan would mean nothing. Check that your build does not skip them.");
            System.exit(1);
        }
        int skipped = skippedTests(copy);
        String note = skipped == 0 ? "" : "Skipped tests: " + skipped + " (no Docker?). A rule only they check shows NOT TESTED.";
        List<String> report = new ArrayList<>();
        int missed = 0, judged = 0;
        Map<String, int[]> totals = new LinkedHashMap<>(); // per kind: not tested, checked
        for (int i = 0; i < guards.size(); i++) {
            Guard guard = guards.get(i);
            Path file = copy.resolve(project.relativize(guard.file()));
            String code = Files.readString(file);
            long line = 1 + code.substring(0, guard.from()).chars().filter(c -> c == '\n').count();
            String where = guard.file().getFileName() + ":" + line;
            System.out.println("Removing " + (i + 1) + " of " + guards.size() + ": " + guard.name() + " in " + where);
            Files.writeString(file, remove(code, guard));
            int result = test(copy, limit);
            String status = result == 0 ? "NOT TESTED" : result == HUNG || testsFailed(copy) ? "caught" : "skipped";
            Files.writeString(file, code);
            if (result == 0) missed++;
            if (!status.equals("skipped")) {
                judged++;
                int[] total = totals.computeIfAbsent(kind(guard), k -> new int[2]);
                total[0] += result == 0 ? 1 : 0;
                total[1]++;
            }
            report.add(String.format("  %-10s  %-20s %s", status, guard.name(), where)
                    + (status.equals("skipped") ? "  (build failed before the tests)" : ""));
        }
        delete(copy);
        String verdict = judged == 0 ? "Nothing could be checked."
                : missed == 0 ? "Your tests noticed all " + judged + "."
                : "Your tests miss " + missed + " of " + judged + ".";
        report.sort(Comparator.comparingInt(row -> row.startsWith("  NOT") ? 0 : row.startsWith("  caught") ? 1 : 2));
        System.out.println();
        report.forEach(System.out::println);
        System.out.println();
        System.out.println(verdict);
        List<String> byKind = new ArrayList<>();
        totals.forEach((kind, total) -> byKind.add(String.format("  %-13s %d of %d not tested", kind, total[0], total[1])
                + (kind.equals("Transactions") && total[0] > 0 ? " (tests often cannot see these)" : "")));
        byKind.forEach(System.out::println);
        if (missed > 0) System.out.println("Delete any NOT TESTED rule and every test still passes.");
        if (skipped > 0) System.out.println(note);
        String page = System.getenv("GITHUB_STEP_SUMMARY"); // shows the result on the GitHub Actions run
        if (page != null) {
            Files.writeString(Path.of(page), "### BreakBoot: " + verdict + "\n" + note + "\n```\n" + String.join("\n", byKind)
                    + "\n\n" + String.join("\n", report)
                    + "\n```\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        }
        if (missed > 0) System.exit(1); // lets CI fail the build
    }

    // a skipped test notices nothing, so scan says how many there were
    static int skippedTests(Path dir) throws IOException {
        var count = Pattern.compile("<testsuite [^>]*skipped=\"(\\d+)\"");
        int n = 0;
        for (String reports : List.of("target/surefire-reports", "target/failsafe-reports", "build/test-results")) {
            if (!Files.isDirectory(dir.resolve(reports))) continue;
            try (var files = Files.walk(dir.resolve(reports))) {
                for (Path file : files.filter(f -> f.toString().endsWith(".xml")).toList()) {
                    var m = count.matcher(new String(Files.readAllBytes(file)));
                    if (m.find()) n += Integer.parseInt(m.group(1));
                }
            }
        }
        return n;
    }

    static void delete(Path dir) {
        try (var paths = Files.walk(dir)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        } catch (IOException e) {
            System.out.println("Could not delete " + dir + ", please remove it yourself.");
        }
    }

    // only failing tests count: a broken build or a style check says nothing about your tests
    static boolean testsFailed(Path dir) throws IOException {
        String log = new String(Files.readAllBytes(dir.resolve(LOG)));
        return log.contains("for the individual test results") // Maven
                || log.contains("There were failing tests"); // Gradle
    }

    static final int HUNG = Integer.MIN_VALUE;

    static int test(Path dir, long limit) throws Exception {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        boolean maven = maven(dir);
        Path wrapper = dir.resolve(maven ? (windows ? "mvnw.cmd" : "mvnw") : (windows ? "gradlew.bat" : "gradlew"));
        String exe = Files.exists(wrapper) ? wrapper.toString() : maven ? "mvn" : "gradle";
        List<String> command = new ArrayList<>();
        if (windows) command.addAll(List.of("cmd", "/c"));
        else if (Files.exists(wrapper)) command.add("sh");
        command.addAll(List.of(exe, "clean", pomHas(dir, "maven-failsafe-plugin") ? "verify" : "test")); // verify runs *IT tests
        // Maven: quiet, no colour codes, no style checks. Gradle's -q would hide the failing test names
        if (maven) command.addAll(List.of("-q", "-B", "-Dcheckstyle.skip", "-Dspring-javaformat.skip",
                "-Dspotless.check.skip", "-Dpmd.skip"));
        var builder = new ProcessBuilder(command).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(dir.resolve(LOG).toFile());
        try {
            var process = builder.start();
            boolean hung = false, slept = false;
            int waits = 0;
            while (true) {
                long before = System.currentTimeMillis();
                boolean done = process.waitFor(3, TimeUnit.SECONDS);
                slept |= System.currentTimeMillis() - before > 20_000; // one 3 s wait only takes this long after sleep
                if (done) break;
                if (++waits * 3 > limit) { // counted in waits, so time asleep does not look like a hang
                    hung = true;
                    var children = process.descendants().toList(); // the test JVM is one of these
                    children.forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly().waitFor();
                    children.forEach(child -> child.onExit().join());
                    break;
                }
                System.out.print(".");
                System.out.flush();
            }
            if (waits > 0) System.out.println();
            int result = hung ? HUNG : process.exitValue();
            if (slept && result != 0) { // sleeping can make tests fail, so only a pass is trusted
                System.out.println("The computer slept during that run. Running it again...");
                return test(dir, limit);
            }
            return result;
        } catch (IOException e) {
            System.out.println("Could not run the build tool. Install Maven or Gradle and try again.");
            System.exit(1);
            return 1;
        }
    }

    static boolean maven(Path dir) {
        return Files.exists(dir.resolve("pom.xml"));
    }

    static boolean pomHas(Path dir, String text) throws IOException {
        return maven(dir) && new String(Files.readAllBytes(dir.resolve("pom.xml"))).contains(text);
    }

    static void copy(Path from, Path to) throws IOException {
        try (var paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path relative = from.relativize(path);
                if (relative.startsWith("target") || relative.startsWith(".git") || relative.startsWith(".gradle")
                        || (!maven(from) && relative.startsWith("build"))) continue;
                if (localLink(path, to.resolve(relative), to)) Files.copy(path, to.resolve(relative), LinkOption.NOFOLLOW_LINKS);
                else Files.copy(path, to.resolve(relative), StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    // node_modules/.bin holds links that break if copied as files; a link is kept only if, from its new place,
    // it still points inside the copy, so that writing to the copy never reaches the original
    static boolean localLink(Path path, Path moved, Path copy) throws IOException {
        if (!Files.isSymbolicLink(path)) return false;
        Path target = Files.readSymbolicLink(path);
        return !target.isAbsolute() && moved.toAbsolutePath().resolveSibling(target).normalize()
                .startsWith(copy.toAbsolutePath().normalize());
    }

    static void save(Path dir, Path original, Bug bug, String daily, String lines, long limit) throws IOException {
        var p = new Properties();
        p.setProperty("start", String.valueOf(System.currentTimeMillis()));
        p.setProperty("bug", bug.rule().name());
        p.setProperty("daily", daily);
        p.setProperty("file", dir.relativize(bug.file()).toString());
        p.setProperty("lines", lines);
        p.setProperty("from", original.toString());
        p.setProperty("limit", String.valueOf(limit));
        p.setProperty("id", id(dir, bug));
        for (Path file : judges(original)) p.setProperty("keep:" + original.relativize(file), fingerprint(file));
        store(dir, p);
    }

    static void store(Path dir, Properties state) throws IOException {
        try (var out = Files.newBufferedWriter(dir.resolve(".breakboot"))) {
            state.store(out, null);
        }
    }

    static Properties state(Path dir) throws IOException {
        if (!Files.exists(dir.resolve(".breakboot"))) {
            System.out.println("Not a BreakBoot copy: " + dir);
            System.exit(1);
        }
        var p = new Properties();
        try (var in = Files.newBufferedReader(dir.resolve(".breakboot"))) {
            p.load(in);
        }
        return p;
    }
}
