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
                case "start" -> { start(dir, ""); return; }
                case "check" -> { check(dir); return; }
                case "giveup" -> { giveUp(dir); return; }
                case "hint" -> { hint(dir); return; }
            }
        }
        System.out.println("Usage: java BreakBoot.java start|check|hint|giveup <folder>, or daily|stats");
    }

    static void start(Path original, String daily) throws Exception {
        if ((!maven(original) && !Files.exists(original.resolve("build.gradle"))
                && !Files.exists(original.resolve("build.gradle.kts"))) || !Files.isDirectory(original.resolve("src/main/java"))) {
            System.out.println("Needs a Maven or Gradle project with src/main/java: " + original);
            return;
        }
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
        try (var files = Files.walk(broken.resolve("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList()) {
                bugs.addAll(find(file, Files.readString(file)));
            }
        }
        for (Bug bug : order(bugs, daily)) {
            String code = Files.readString(bug.file());
            var time = Files.getLastModifiedTime(bug.file());
            String planted = apply(bug.rule(), code, bug.at());
            Files.writeString(bug.file(), planted);
            Files.setLastModifiedTime(bug.file(), time); // no "last edited" giveaway
            int result = test(broken, limit);
            // keep only bugs that the tests catch; a compile error or a hang is no puzzle
            if (result != 0 && result != HUNG && compiled(broken)) {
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
        addScore(daily, String.valueOf(seconds));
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

    static void addScore(String daily, String time) throws IOException {
        Files.writeString(SCORES, daily + "," + time + System.lineSeparator(),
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
            if (!daily.isEmpty() && !played(daily)) addScore(daily, "gaveup");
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

    static boolean compiled(Path dir) throws IOException {
        String log = new String(Files.readAllBytes(dir.resolve(LOG)));
        return !log.contains("Compilation failure") && !log.contains("Compilation failed"); // Maven, Gradle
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
        command.addAll(List.of(exe, "clean", "test"));
        // Maven: quiet, no colour codes. Gradle's -q would hide the failing test names
        if (maven) command.addAll(List.of("-q", "-B"));
        var builder = new ProcessBuilder(command).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(dir.resolve(LOG).toFile());
        try {
            var process = builder.start();
            long deadline = System.currentTimeMillis() + limit * 1000;
            boolean hung = false;
            int dots = 0;
            while (!process.waitFor(3, TimeUnit.SECONDS)) {
                if (System.currentTimeMillis() > deadline) {
                    hung = true;
                    var children = process.descendants().toList(); // the test JVM is one of these
                    children.forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly().waitFor();
                    children.forEach(child -> child.onExit().join());
                    break;
                }
                System.out.print(".");
                System.out.flush();
                dots++;
            }
            if (dots > 0) System.out.println();
            return hung ? HUNG : process.exitValue();
        } catch (IOException e) {
            System.out.println("Could not run the build tool. Install Maven or Gradle and try again.");
            System.exit(1);
            return 1;
        }
    }

    static boolean maven(Path dir) {
        return Files.exists(dir.resolve("pom.xml"));
    }

    static void copy(Path from, Path to) throws IOException {
        try (var paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path relative = from.relativize(path);
                if (relative.startsWith("target") || relative.startsWith(".git") || relative.startsWith(".gradle")
                        || (!maven(from) && relative.startsWith("build"))) continue;
                Files.copy(path, to.resolve(relative), StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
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
