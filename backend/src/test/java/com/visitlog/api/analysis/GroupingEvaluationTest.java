package com.visitlog.api.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.visitlog.api.analysis.VisitGrouper.Group;
import com.visitlog.api.analysis.VisitGrouper.Kind;

/**
 * Measures pairwise precision, recall and F1 of visit grouping on labeled synthetic trips, from JPEG bytes through EXIF
 * extraction to groups. Run with {@code ./mvnw test -Dtest=GroupingEvaluationTest}; the table is printed and written to
 * target/grouping-evaluation.md, the generated photos to target/grouping-samples. Results: docs/evaluation.md.
 */
class GroupingEvaluationTest {

    private static final double ORIGIN_LAT = 35.1587;
    private static final double ORIGIN_LON = 129.1604;
    private static final double METERS_PER_DEGREE = 111_195.08;
    private static final int GAP_MINUTES = 45;
    private static final int RADIUS_METERS = 120;

    private record Labeled(String trip, String name, String visit, byte[] jpeg, PhotoMetadata metadata) {
        boolean complete() {
            return metadata.takenAt() != null && metadata.hasGps();
        }
    }

    private record Counts(int tp, int fp, int fn) {
        Counts plus(Counts other) {
            return new Counts(tp + other.tp, fp + other.fp, fn + other.fn);
        }

        String row() {
            return "%d | %d | %d | %s | %s | %s".formatted(tp, fp, fn, ratio(tp, tp + fp), ratio(tp, tp + fn),
                    ratio(2 * tp, 2 * tp + fp + fn));
        }

        private static String ratio(int part, int whole) {
            return whole == 0 ? "-" : String.format(Locale.ROOT, "%.3f", (double) part / whole);
        }
    }

    @Test
    void measuresPairwisePrecisionRecallAndF1() throws IOException {
        Map<String, List<Labeled>> trips = load();
        VisitGrouper grouper = new VisitGrouper(Duration.ofMinutes(GAP_MINUTES), RADIUS_METERS);
        Function<List<Labeled>, Map<Labeled, Integer>> current = photos -> autoGroups(grouper, photos);
        Function<List<Labeled>, Map<Labeled, Integer>> baseline = GroupingEvaluationTest::distanceOnly;

        int photos = trips.values().stream().mapToInt(List::size).sum();
        long complete = trips.values().stream().flatMap(List::stream).filter(Labeled::complete).count();
        StringBuilder report = new StringBuilder("Trips %d, photos %d, with time and GPS %d. Limits %d min, %d m.%n%n"
                .formatted(trips.size(), photos, complete, GAP_MINUTES, RADIUS_METERS));
        report.append("| Method | Pairs | TP | FP | FN | Precision | Recall | F1 |\n| --- | --- | --- | --- | --- | --- | --- | --- |\n");
        Counts all = total(trips, current, p -> true);
        Counts eligible = total(trips, current, Labeled::complete);
        Counts baselineAll = total(trips, baseline, p -> true);
        Counts baselineEligible = total(trips, baseline, Labeled::complete);
        report.append("| Time and distance | all photos | ").append(all.row()).append(" |\n");
        report.append("| Time and distance | time and GPS present | ").append(eligible.row()).append(" |\n");
        report.append("| Distance only | all photos | ").append(baselineAll.row()).append(" |\n");
        report.append("| Distance only | time and GPS present | ").append(baselineEligible.row()).append(" |\n");
        report.append("\nPhotos in REVIEW drafts count as not paired with anything.\n\n| Trip (time and distance, all photos) | TP | FP | FN | Precision | Recall | F1 |\n"
                + "| --- | --- | --- | --- | --- | --- | --- |\n");
        trips.forEach((trip, items) ->
                report.append("| ").append(trip).append(" | ").append(count(items, current, p -> true).row()).append(" |\n"));

        Files.createDirectories(Path.of("target"));
        Files.writeString(Path.of("target", "grouping-evaluation.md"), report);
        System.out.println(report);

        // Photos without GPS or time must never be paired automatically.
        for (List<Labeled> items : trips.values()) {
            assertThat(current.apply(items).keySet()).allMatch(Labeled::complete);
        }
        // Pinned so that docs/evaluation.md cannot go stale: update both together when rules or labels change.
        assertThat(all).isEqualTo(new Counts(22, 4, 13));
        assertThat(eligible).isEqualTo(new Counts(22, 4, 8));
        assertThat(baselineAll).isEqualTo(new Counts(28, 20, 7));
        assertThat(baselineEligible).isEqualTo(new Counts(26, 20, 4));
    }

    private static Map<Labeled, Integer> autoGroups(VisitGrouper grouper, List<Labeled> photos) {
        Map<Labeled, Integer> assigned = new LinkedHashMap<>();
        int index = 0;
        for (Group<Labeled> group : grouper.group(photos, Labeled::metadata)) {
            // REVIEW drafts make no claim that their photos belong together, so they predict no pairs.
            if (group.kind() == Kind.AUTO) {
                for (Labeled photo : group.photos()) {
                    assigned.put(photo, index);
                }
            }
            index++;
        }
        return assigned;
    }

    /** Baseline: joins the first group whose first photo is within the limit, ignoring time. */
    private static Map<Labeled, Integer> distanceOnly(List<Labeled> photos) {
        Map<Labeled, Integer> assigned = new LinkedHashMap<>();
        List<Geo.Point> anchors = new ArrayList<>();
        for (Labeled photo : photos) {
            if (!photo.metadata().hasGps()) {
                continue;
            }
            Geo.Point point = Geo.Point.of(photo.metadata());
            int index = 0;
            while (index < anchors.size() && Geo.meters(anchors.get(index), point) > RADIUS_METERS) {
                index++;
            }
            if (index == anchors.size()) {
                anchors.add(point);
            }
            assigned.put(photo, index);
        }
        return assigned;
    }

    private static Counts total(Map<String, List<Labeled>> trips, Function<List<Labeled>, Map<Labeled, Integer>> method,
                                Predicate<Labeled> included) {
        return trips.values().stream().map(items -> count(items, method, included))
                .reduce(new Counts(0, 0, 0), Counts::plus);
    }

    /** The method always sees the whole upload; {@code included} only limits which pairs are scored. */
    private static Counts count(List<Labeled> items, Function<List<Labeled>, Map<Labeled, Integer>> method,
                                Predicate<Labeled> included) {
        Map<Labeled, Integer> assigned = method.apply(items);
        List<Labeled> scored = items.stream().filter(included).toList();
        int tp = 0;
        int fp = 0;
        int fn = 0;
        for (int i = 0; i < scored.size(); i++) {
            for (int j = i + 1; j < scored.size(); j++) {
                boolean same = scored.get(i).visit().equals(scored.get(j).visit());
                Integer group = assigned.get(scored.get(i));
                boolean paired = group != null && group.equals(assigned.get(scored.get(j)));
                tp += same && paired ? 1 : 0;
                fp += !same && paired ? 1 : 0;
                fn += same && !paired ? 1 : 0;
            }
        }
        return new Counts(tp, fp, fn);
    }

    private static Map<String, List<Labeled>> load() throws IOException {
        ExifExtractor extractor = new ExifExtractor();
        Map<String, List<Labeled>> trips = new LinkedHashMap<>();
        List<String> lines = Files.readAllLines(Path.of("src/test/resources/grouping/evaluation.csv")).stream()
                .filter(line -> !line.isBlank() && !line.startsWith("#")).skip(1).toList();
        for (String line : lines) {
            String[] cells = line.split(",", -1);
            assertThat(cells).hasSize(8);
            Double latitude = null;
            Double longitude = null;
            if (!cells[5].isEmpty()) {
                latitude = ORIGIN_LAT + Double.parseDouble(cells[5]) / METERS_PER_DEGREE;
                longitude = ORIGIN_LON
                        + Double.parseDouble(cells[6]) / (METERS_PER_DEGREE * Math.cos(Math.toRadians(ORIGIN_LAT)));
            }
            Color color = Color.getHSBColor((cells[2].hashCode() & 0xFF) / 255f, 0.35f, 0.85f);
            byte[] jpeg = SyntheticPhoto.of(emptyToNull(cells[3]), emptyToNull(cells[4]), latitude, longitude)
                    .rotated(Integer.parseInt(cells[7])).jpeg(800, 600, color);
            Path file = Path.of("target", "grouping-samples", cells[0], cells[1] + ".jpg");
            Files.createDirectories(file.getParent());
            Files.write(file, jpeg);
            trips.computeIfAbsent(cells[0], trip -> new ArrayList<>())
                    .add(new Labeled(cells[0], cells[1], cells[2], jpeg, extractor.extract(jpeg)));
        }
        return trips;
    }

    private static String emptyToNull(String cell) {
        return cell.isEmpty() ? null : cell;
    }
}
