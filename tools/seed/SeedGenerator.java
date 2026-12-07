import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Deterministic generator for {@code changes/002-seed-policies.sql} (Liquibase context {@code seed}).
 *
 * <p>Run from the repository root (JDK 25, no dependencies):
 * <pre>java tools/seed/SeedGenerator.java src/main/resources/db/changelog/changes/002-seed-policies.sql</pre>
 *
 * <p>The same random seed always produces the same file, byte for byte. Once 002 has been applied
 * anywhere, do NOT regenerate it with different rules: Liquibase would reject the changed checksum.
 * Add a new changeset instead.
 *
 * <p>Rules (NOTES.md A6, D24; prompts/03-database.md):
 * <ul>
 *   <li>240 rows, 30 per region; every status, line of business, region and currency present.</li>
 *   <li>Currency: local where the brief lists it (SG, HK, AU, JP, TH), ~10% of those in USD; MY, ID, PH always USD.</li>
 *   <li>Dates are offsets from {@code CURRENT_DATE}, never fixed dates, so the data stays consistent
 *       whenever the database is created. Expiry = effective + 365 days.</li>
 *   <li>Status matches dates: ACTIVE covers today, EXPIRED ended in the past, PENDING starts in the
 *       future, CANCELLED anywhere in the last 3 years. Some ACTIVE policies expire within 30 days.</li>
 *   <li>Premiums are log-distributed: individuals 1,000–25,000, companies 10,000–5,000,000.</li>
 *   <li>Exactly 12 rows (5%) are already flagged for review.</li>
 * </ul>
 */
public final class SeedGenerator {

    private static final long RANDOM_SEED = 20251204L;
    private static final int ROWS_PER_REGION = 30;
    private static final int FLAGGED_ROWS = 12;
    private static final int ROWS_PER_INSERT = 40;
    private static final int POLICY_TERM_DAYS = 365;

    enum Status { ACTIVE, EXPIRED, PENDING, CANCELLED }
    enum LineOfBusiness { PROPERTY, CASUALTY, A_AND_H, MARINE }
    enum Currency { USD, SGD, HKD, AUD, JPY, THB }

    record RegionData(String code, Currency localCurrency, List<String> people, List<String> companies,
                      List<String> underwriters) {}

    record Row(UUID id, String policyNumber, String holder, LineOfBusiness lob, Status status,
               BigDecimal premium, Currency currency, int effectiveOffset, String region, String underwriter,
               boolean flagged, int createdMinutesAgo, int updatedMinutesAgo) {

        int expiryOffset() {
            return effectiveOffset + POLICY_TERM_DAYS;
        }
    }

    private static final List<RegionData> REGIONS = List.of(
            new RegionData("SINGAPORE", Currency.SGD,
                    List.of("Tan Wei Ming", "Lim Hui Min", "Ng Jun Jie", "Siti Nurhaliza binte Rahman",
                            "Rajesh Kumar Subramaniam", "Chua Li Ting", "Goh Kai Wen", "Nur Aisyah binte Ismail"),
                    List.of("Straits Harbour Logistics Pte Ltd", "Marina Precision Engineering Pte Ltd",
                            "Tanjong Cold Chain Pte Ltd", "Jurong Petrochem Services Pte Ltd",
                            "Bukit Timah Medical Group Pte Ltd"),
                    List.of("Priya Nair", "Daniel Ong")),
            new RegionData("HONG_KONG", Currency.HKD,
                    List.of("Chan Ka Ho", "Wong Wing Yan", "Cheung Chi Keung", "Leung Hoi Ying", "Lau Man Kit",
                            "Ho Siu Fung", "Kelvin Tsang", "Michelle Yeung"),
                    List.of("Victoria Harbour Trading Co., Ltd.", "Kowloon Bay Electronics Ltd",
                            "Lantau Ferry Services Ltd", "Tsuen Wan Garment Holdings Ltd",
                            "Aberdeen Seafood Distribution Ltd"),
                    List.of("Grace Lam", "Vincent Yip")),
            new RegionData("AUSTRALIA", Currency.AUD,
                    List.of("Oliver Smith", "Charlotte Jones", "Jack Williams", "Amelia Brown", "Liam Nguyen",
                            "Isla Wilson", "Noah Taylor", "Mia Kelly"),
                    List.of("Southern Cross Agribusiness Pty Ltd", "Coral Coast Tourism Pty Ltd",
                            "Pilbara Haulage Pty Ltd", "Hunter Valley Vineyards Pty Ltd",
                            "Bass Strait Freight Pty Ltd"),
                    List.of("Sarah Mitchell", "James O'Connor")),
            new RegionData("JAPAN", Currency.JPY,
                    List.of("Haruto Sato", "Yui Suzuki", "Sota Takahashi", "Hina Tanaka", "Ren Watanabe",
                            "Aoi Ito", "Kaito Yamamoto", "Sakura Nakamura"),
                    List.of("Sakura Precision Components K.K.", "Kansai Marine Transport Co., Ltd.",
                            "Hokuriku Textile Co., Ltd.", "Setouchi Shipbuilding Co., Ltd.",
                            "Tohoku Food Processing K.K."),
                    List.of("Kenji Mori", "Aiko Fujita")),
            new RegionData("THAILAND", Currency.THB,
                    List.of("Somchai Srisuk", "Siriporn Chaiyaporn", "Anan Wongsakul", "Kanya Rattanakorn",
                            "Prasert Boonmee", "Naree Suksawat", "Thanawat Phromma", "Pimchanok Saelim"),
                    List.of("Chao Phraya Rice Mills Co., Ltd.", "Andaman Resort Holdings Co., Ltd.",
                            "Siam Rubber Products Co., Ltd.", "Laem Chabang Container Services Co., Ltd.",
                            "Chiang Mai Handicraft Exports Co., Ltd."),
                    List.of("Natthaporn Chaiyasit", "Krit Phongsri")),
            new RegionData("MALAYSIA", Currency.USD,
                    List.of("Ahmad Faizal bin Ismail", "Nurul Aina binti Hassan", "Lee Chong Hwa",
                            "Kavitha a/p Ramasamy", "Muhammad Hafiz bin Yusof", "Tan Mei Ling",
                            "Arjun s/o Krishnan", "Siti Aminah binti Abdullah"),
                    List.of("Klang Valley Plastics Sdn Bhd", "Penang Semiconductor Assembly Sdn Bhd",
                            "Borneo Timber Exports Sdn Bhd", "Johor Palm Refinery Sdn Bhd",
                            "Melaka Strait Shipping Sdn Bhd"),
                    List.of("Farah Aziz", "Jason Teoh")),
            new RegionData("INDONESIA", Currency.USD,
                    List.of("Budi Santoso", "Siti Rahmawati", "Agus Setiawan", "Dewi Lestari", "Andi Wijaya",
                            "Rina Kusuma", "Hendra Gunawan", "Putri Handayani"),
                    List.of("PT Nusantara Shipping Lines", "PT Bandung Garment Industries",
                            "PT Sumatra Palm Processing", "PT Surabaya Steel Fabrication",
                            "PT Bali Hospitality Group"),
                    List.of("Rizky Pratama", "Maya Sari")),
            new RegionData("PHILIPPINES", Currency.USD,
                    List.of("Jose Miguel Santos", "Maria Cristina Dela Cruz", "Juan Carlos Bautista",
                            "Ana Marie Garcia", "Mark Anthony Villanueva", "Kristine Joy Mendoza",
                            "Paolo Reyes", "Angelica Ramos"),
                    List.of("Visayas Inter-Island Shipping Corp.", "Luzon Agri-Ventures Inc.",
                            "Cebu Furniture Makers Corp.", "Mindanao Banana Growers Cooperative",
                            "Manila Bay BPO Solutions Inc."),
                    List.of("Carlo Mendoza", "Liza Ramos")));

    private final Random random = new Random(RANDOM_SEED);

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("usage: java tools/seed/SeedGenerator.java <output .sql file>");
            System.exit(2);
        }
        SeedGenerator generator = new SeedGenerator();
        List<Row> rows = generator.generate();
        verify(rows);
        Files.writeString(Path.of(args[0]), render(rows), StandardCharsets.UTF_8);
        System.out.println("Wrote " + rows.size() + " rows to " + args[0]);
    }

    private List<Row> generate() {
        List<Row> rows = new ArrayList<>();
        Set<Integer> usedNumbers = new HashSet<>();
        for (RegionData region : REGIONS) {
            for (int i = 0; i < ROWS_PER_REGION; i++) {
                rows.add(row(region, usedNumbers));
            }
        }
        // Flag exactly FLAGGED_ROWS distinct rows.
        Set<Integer> flaggedIndexes = new HashSet<>();
        while (flaggedIndexes.size() < FLAGGED_ROWS) {
            flaggedIndexes.add(random.nextInt(rows.size()));
        }
        List<Row> result = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (flaggedIndexes.contains(i)) {
                // Flagging happened after creation: move updatedAt forward (still in the past).
                int updated = Math.max(0, r.createdMinutesAgo() - 1 - random.nextInt(Math.max(1, Math.min(r.createdMinutesAgo(), 30 * 24 * 60))));
                r = new Row(r.id(), r.policyNumber(), r.holder(), r.lob(), r.status(), r.premium(), r.currency(),
                        r.effectiveOffset(), r.region(), r.underwriter(), true, r.createdMinutesAgo(), updated);
            }
            result.add(r);
        }
        return result;
    }

    private Row row(RegionData region, Set<Integer> usedNumbers) {
        UUID id = new UUID(
                (random.nextLong() & 0xffffffffffff0fffL) | 0x0000000000004000L,   // version 4
                (random.nextLong() & 0x3fffffffffffffffL) | 0x8000000000000000L);  // IETF variant
        int number;
        do {
            number = 1 + random.nextInt(99_999);
        } while (!usedNumbers.add(number));
        String policyNumber = "POL-%06d".formatted(number);

        LineOfBusiness lob = pick(new double[] {0.30, 0.30, 0.25, 0.15}, LineOfBusiness.values());
        boolean individual = lob == LineOfBusiness.A_AND_H ? random.nextDouble() < 0.5 : random.nextDouble() < 0.1;
        String holder = individual ? pick(region.people()) : pick(region.companies());

        Status status = pick(new double[] {0.50, 0.22, 0.12, 0.16}, Status.values());
        int effectiveOffset = switch (status) {
            // ACTIVE covers today; ~15% of them expire within the next 30 days.
            case ACTIVE -> random.nextDouble() < 0.15
                    ? -(336 + random.nextInt(29))      // expiry in 1..29 days
                    : -random.nextInt(336);            // expiry in 30..365 days
            case EXPIRED -> -(366 + random.nextInt(730));   // expiry 1..730 days ago
            case PENDING -> 1 + random.nextInt(90);         // starts in 1..90 days
            case CANCELLED -> -random.nextInt(1096);        // any time in the last 3 years
        };

        BigDecimal premium = individual
                ? logUniform(1_000, 25_000)
                : logUniform(10_000, 5_000_000);

        Currency currency = region.localCurrency() == Currency.USD || random.nextDouble() < 0.10
                ? Currency.USD
                : region.localCurrency();

        // Created 7..45 days before the effective date, never in the future; PENDING ones 1..30 days ago.
        int createdDaysAgo = status == Status.PENDING
                ? 1 + random.nextInt(30)
                : -effectiveOffset + 7 + random.nextInt(39);
        int createdMinutesAgo = createdDaysAgo * 24 * 60 + random.nextInt(12 * 60);
        // Last change: same as creation, or a status change some time later (still in the past).
        int updatedMinutesAgo = status == Status.ACTIVE || status == Status.PENDING
                ? createdMinutesAgo
                : random.nextInt(createdMinutesAgo + 1);

        return new Row(id, policyNumber, holder, lob, status, premium, currency, effectiveOffset, region.code(),
                pick(region.underwriters()), false, createdMinutesAgo, updatedMinutesAgo);
    }

    private BigDecimal logUniform(double min, double max) {
        double value = StrictMath.exp(StrictMath.log(min) + random.nextDouble() * (StrictMath.log(max) - StrictMath.log(min)));
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
        return rounded.max(BigDecimal.valueOf(min).setScale(2)).min(BigDecimal.valueOf(max).setScale(2));
    }

    private <T> T pick(List<T> values) {
        return values.get(random.nextInt(values.size()));
    }

    private <T> T pick(double[] weights, T[] values) {
        double r = random.nextDouble();
        double cumulative = 0;
        for (int i = 0; i < values.length; i++) {
            cumulative += weights[i];
            if (r < cumulative) {
                return values[i];
            }
        }
        return values[values.length - 1];
    }

    /** Fails generation if the output would break any rule; the SQL file is only written when this passes. */
    private static void verify(List<Row> rows) {
        require(rows.size() == REGIONS.size() * ROWS_PER_REGION, "row count");
        EnumSet<Status> statuses = EnumSet.noneOf(Status.class);
        EnumSet<LineOfBusiness> lobs = EnumSet.noneOf(LineOfBusiness.class);
        EnumSet<Currency> currencies = EnumSet.noneOf(Currency.class);
        Set<String> regions = new HashSet<>();
        long expiringSoon = 0;
        long flagged = 0;
        for (Row r : rows) {
            statuses.add(r.status());
            lobs.add(r.lob());
            currencies.add(r.currency());
            regions.add(r.region());
            if (r.flagged()) {
                flagged++;
            }
            switch (r.status()) {
                case ACTIVE -> require(r.effectiveOffset() <= 0 && r.expiryOffset() > 0, "ACTIVE covers today: " + r);
                case EXPIRED -> require(r.expiryOffset() < 0, "EXPIRED in the past: " + r);
                case PENDING -> require(r.effectiveOffset() > 0, "PENDING in the future: " + r);
                case CANCELLED -> require(r.effectiveOffset() >= -1095 && r.effectiveOffset() <= 0, "CANCELLED in last 3y: " + r);
            }
            if (r.status() == Status.ACTIVE && r.expiryOffset() <= 30) {
                expiringSoon++;
            }
            require(r.premium().compareTo(BigDecimal.valueOf(1_000)) >= 0
                    && r.premium().compareTo(BigDecimal.valueOf(5_000_000)) <= 0, "premium range: " + r);
            require(r.updatedMinutesAgo() <= r.createdMinutesAgo(), "updatedAt >= createdAt: " + r);
        }
        require(statuses.size() == Status.values().length, "all statuses " + statuses);
        require(lobs.size() == LineOfBusiness.values().length, "all lines of business " + lobs);
        require(currencies.size() == Currency.values().length, "all currencies " + currencies);
        require(regions.size() == REGIONS.size(), "all regions " + regions);
        require(expiringSoon >= 5, "ACTIVE policies expiring within 30 days: " + expiringSoon);
        require(flagged == FLAGGED_ROWS, "flagged rows: " + flagged);
        Map<String, Currency> local = Map.of("MALAYSIA", Currency.USD, "INDONESIA", Currency.USD, "PHILIPPINES", Currency.USD);
        for (Row r : rows) {
            if (local.containsKey(r.region())) {
                require(r.currency() == Currency.USD, "MY/ID/PH use USD: " + r);
            }
        }
    }

    private static void require(boolean condition, String rule) {
        if (!condition) {
            throw new IllegalStateException("Seed rule violated: " + rule);
        }
    }

    private static String render(List<Row> rows) {
        StringBuilder sql = new StringBuilder();
        sql.append("--liquibase formatted sql\n\n");
        sql.append("-- GENERATED by tools/seed/SeedGenerator.java (random seed ").append(RANDOM_SEED)
                .append("). Do not edit by hand.\n");
        sql.append("-- Dates are offsets from CURRENT_DATE (D24). Postgres-specific, dev-only (dbms: postgresql).\n\n");
        sql.append("--changeset policy-bff:002-seed-policies context:seed dbms:postgresql\n");
        sql.append("--comment: ").append(rows.size())
                .append(" realistic APAC policies covering every status, line of business, region and currency (A6, D24)\n");
        String columns = "INSERT INTO policy (id, policy_number, policyholder_name, line_of_business, status, "
                + "premium_amount, currency, effective_date, expiry_date, region, underwriter, flagged_for_review, "
                + "created_at, updated_at) VALUES\n";
        for (int start = 0; start < rows.size(); start += ROWS_PER_INSERT) {
            sql.append(columns);
            List<Row> batch = rows.subList(start, Math.min(start + ROWS_PER_INSERT, rows.size()));
            for (int i = 0; i < batch.size(); i++) {
                sql.append(values(batch.get(i))).append(i == batch.size() - 1 ? ";\n" : ",\n");
            }
        }
        sql.append("--rollback DELETE FROM policy WHERE id IN (\n");
        for (int i = 0; i < rows.size(); i++) {
            sql.append("--rollback   '").append(rows.get(i).id()).append('\'')
                    .append(i == rows.size() - 1 ? "\n" : ",\n");
        }
        sql.append("--rollback );\n");
        return sql.toString();
    }

    private static String values(Row r) {
        return "  ('%s', '%s', %s, '%s', '%s', %s, '%s', %s, %s, '%s', %s, %s, %s, %s)".formatted(
                r.id(), r.policyNumber(), quote(r.holder()), r.lob(), r.status(), r.premium().toPlainString(),
                r.currency(), dateOffset(r.effectiveOffset()), dateOffset(r.expiryOffset()), r.region(),
                quote(r.underwriter()), r.flagged() ? "TRUE" : "FALSE",
                timestampAgo(r.createdMinutesAgo()), timestampAgo(r.updatedMinutesAgo()));
    }

    private static String quote(String text) {
        return "'" + text.replace("'", "''") + "'";
    }

    private static String dateOffset(int days) {
        if (days == 0) {
            return "CURRENT_DATE";
        }
        return days > 0 ? "CURRENT_DATE + " + days : "CURRENT_DATE - " + (-days);
    }

    private static String timestampAgo(int minutes) {
        int days = minutes / (24 * 60);
        int hours = (minutes / 60) % 24;
        int mins = minutes % 60;
        return "CURRENT_TIMESTAMP - INTERVAL '%d days %02d:%02d'".formatted(days, hours, mins);
    }
}
