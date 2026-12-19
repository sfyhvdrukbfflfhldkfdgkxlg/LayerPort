package io.layerport;

import java.util.*;
import java.util.regex.*;
import org.apache.maven.artifact.versioning.ComparableVersion;

/** Fabric's whitespace intersection and JSON alternatives are distinct from Maven interval unions. */
final class Versions {
    static int compare(String a, String b) {
        return new ComparableVersion(a).compareTo(new ComparableVersion(b));
    }

    static boolean accepts(String actual, String rule) {
        rule = rule.trim();
        if (rule.isEmpty() || rule.equals("*")) return true;
        if (rule.startsWith("[") || rule.startsWith("(")) return maven(actual, rule);
        boolean accepted = false;
        for (String or : rule.split("\\s*\\|\\|\\s*", -1)) {
            if (or.isEmpty()) throw new IllegalArgumentException("Empty version alternative " + rule);
            boolean ok = true;
            for (String token : or.split("\\s+")) {
                ok &= test(actual, token);
            }
            accepted |= ok;
        }
        return accepted;
    }

    private static boolean maven(String actual, String rule) {
        boolean any = false;
        int pos = 0;
        while (pos < rule.length()) {
            int end = pos;
            while (end < rule.length() && "])".indexOf(rule.charAt(end)) < 0) end++;
            if (end == rule.length() || "[(".indexOf(rule.charAt(pos)) < 0)
                throw new IllegalArgumentException("Invalid Maven range " + rule);
            String[] limits = rule.substring(pos + 1, end).split(",", -1);
            boolean lower = rule.charAt(pos) == '[', upper = rule.charAt(end) == ']';
            String a = limits[0].trim();
            if (limits.length == 1 && lower && upper && !a.isEmpty()) any |= compare(actual, a) == 0;
            else if (limits.length == 2) {
                String b = limits[1].trim();
                if ((a.isEmpty() && b.isEmpty()) || (!a.isEmpty() && !b.isEmpty() && compare(a,b) > 0))
                    throw new IllegalArgumentException("Invalid Maven limits " + rule);
                any |= (a.isEmpty() || compare(actual, a) >= (lower ? 0 : 1))
                    && (b.isEmpty() || compare(actual, b) <= (upper ? 0 : -1));
            } else throw new IllegalArgumentException("Invalid Maven range " + rule);
            pos = end + 1;
            if (pos == rule.length()) break;
            if (rule.charAt(pos++) != ',') throw new IllegalArgumentException("Invalid interval separator " + rule);
            while (pos < rule.length() && rule.charAt(pos) == ' ') pos++;
            if (pos == rule.length()) throw new IllegalArgumentException("Missing Maven interval " + rule);
        }
        return any;
    }

    private static final Pattern TOKEN = Pattern.compile("^(>=|<=|>|<|=|~|\\^)?([^<>=~^|\\s]+)$");

    private static boolean test(String actual, String token) {
        if (token.equals("*")) return true;
        Matcher match = TOKEN.matcher(token);
        if (!match.matches()) throw new IllegalArgumentException("Invalid dependency predicate " + token);
        String op = match.group(1) == null ? "=" : match.group(1);
        String v = match.group(2).split("\\+", 2)[0];
        actual = actual.split("\\+", 2)[0];
        String[] parts = v.split("\\.");
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].matches("[xX*]")) {
                if (!op.equals("=")) throw new IllegalArgumentException("Wildcard with comparator " + token);
                for (int j=i+1; j<parts.length; j++)
                    if (!parts[j].matches("[xX*]")) throw new IllegalArgumentException("Non-trailing wildcard " + token);
                if (i == 0) return true;
                String prefix = String.join(".", Arrays.copyOf(parts, i));
                return test(actual, (i == 1 ? "^" : "~") + prefix);
            }
        }
        int cmp = compareFabric(actual, v);
        switch (op) {
        case ">": return cmp > 0;
        case ">=": return cmp >= 0;
        case "<": return cmp < 0;
        case "<=": return cmp <= 0;
        case "~": case "^":
            // Fabric ^ keeps the major, including zero. ~ keeps the major and minor.
            if (cmp < 0) return false;
            String[] numeric = v.split("-", 2)[0].split("\\.");
            String[] current = actual.split("-", 2)[0].split("\\.");
            for (int i=0; i<(op.equals("~") ? 2 : 1); i++)
                if (component(numeric,i) != component(current,i)) return false;
            return true;
        default: return cmp == 0;
        }
    }

    private static int component(String[] parts, int index) {
        return index >= parts.length ? 0 : Integer.parseInt(parts[index]);
    }

    private static final Pattern SEMVER = Pattern.compile("\\d+(\\.\\d+)*(-[a-zA-Z0-9.-]*)?");

    static int compareFabric(String a, String b) {
        if (!SEMVER.matcher(a).matches() || !SEMVER.matcher(b).matches()) return a.compareTo(b);
        String[] x = a.split("-",2), y = b.split("-",2);
        String[] left = x[0].split("\\."), right = y[0].split("\\.");
        for (int i=0; i<Math.max(left.length,right.length); i++) {
            int cmp = Integer.compare(component(left,i),component(right,i));
            if (cmp != 0) return cmp;
        }
        if (x.length == 1 || y.length == 1) return y.length - x.length;
        left = x[1].split("\\."); right = y[1].split("\\.");
        for (int i=0; i<Math.min(left.length,right.length); i++) {
            boolean ln = left[i].matches("0|[1-9][0-9]*"), rn = right[i].matches("0|[1-9][0-9]*");
            if (ln != rn) return ln ? -1 : 1;
            if (ln && left[i].length() != right[i].length()) return left[i].length() - right[i].length();
            int cmp = left[i].compareTo(right[i]);
            if (cmp != 0) return cmp;
        }
        return left.length - right.length;
    }

    /** Normalize a release train only if the given declaration permits that patch. */
    static String train(String raw, String constraint) {
        if (raw == null) return null;
        for (String v : Game.versions()) {
            if (!accepts(v, constraint)) continue;
            if (raw.equals(v) || (raw.matches("(?:1|26)\\.\\d+") && v.startsWith(raw + "."))) return v;
        }
        return null;
    }

    static String infer(String target, String declared, String hint, String file, String fallback) {
        // 1.12 is a separate source schema, including an exact [1.12] constraint.
        if ("1.12".equals(hint) && "[1.12]".equals(declared)) return "1.12";
        String found = train(hint, declared);
        if (found != null) return found;
        for (String v : Game.versions()) {
            if (Pattern.compile("(?<![0-9.])" + Pattern.quote(v) + "(?![0-9]|\\.\\d)").matcher(file).find()
                    && accepts(v, declared)) return v;
        }
        List<String> possible = new ArrayList<>();
        for (String v : Game.versions()) if (accepts(v, declared)) possible.add(v);
        if (possible.size() == 1) return possible.get(0);
        if (fallback != null && possible.contains(fallback)) return fallback;
        Matcher low = Pattern.compile("(?:^|[\\[=(>~^ ])((?:1|26)\\.\\d+(?:\\.\\d+)?)").matcher(declared);
        if (low.find()) {
            String lower = train(low.group(1), declared);
            if (lower != null) return lower;
            String[] parts = low.group(1).split("\\.");
            if (parts.length == 3) {
                String release = train(parts[0] + "." + parts[1], declared);
                if (release != null) return release;
            }
        }
        if (possible.contains(target) && (hint == null || hint.isEmpty())) return target;
        return null;
    }
}
