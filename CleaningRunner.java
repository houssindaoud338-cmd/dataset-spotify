package com.nathafly.cleaning;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Nettoie artists.csv et tracks.csv en lecture "streaming"
 * (ligne par ligne) pour ne pas saturer la mémoire.
 */
@Component
public class CleaningRunner implements CommandLineRunner {

    @Value("${cleaning.input}")
    private String input;

    @Value("${cleaning.output}")
    private String output;

    private static final List<String> AUDIO_0_1 = List.of(
            "danceability", "energy", "speechiness", "acousticness",
            "instrumentalness", "liveness", "valence");

    private static final Pattern ITEM = Pattern.compile("'([^']*)'|\"([^\"]*)\"");

    private final List<String> rapport = new ArrayList<>();

    @Override
    public void run(String... args) throws Exception {
        Path out = Paths.get(output);
        Files.createDirectories(out);

        ZipFile zip = input.toLowerCase().endsWith(".zip") ? new ZipFile(input) : null;
        try {
            nettoyerArtists(ouvrir(zip, "artists.csv"), out.resolve("artists_clean.csv"));
            nettoyerTracks(ouvrir(zip, "tracks.csv"), out.resolve("tracks_clean.csv"));
        } finally {
            if (zip != null) zip.close();
        }

        Files.write(out.resolve("rapport_nettoyage.txt"), rapport, StandardCharsets.UTF_8);
        rapport.forEach(System.out::println);
        System.out.println("Fichiers écrits dans : " + out.toAbsolutePath());
    }

    // ---------------------------------------------------------------- ARTISTS
    private void nettoyerArtists(InputStream in, Path dest) throws IOException {
        long lus = 0, ecrits = 0, sansIdNom = 0, doublons = 0, erreurs = 0;
        Set<String> vus = new HashSet<>();

        try (CSVParser p = parser(in);
             CSVPrinter w = printer(dest,
                     "id", "followers", "genres", "name", "popularity", "nb_genres")) {

            for (CSVRecord r : p) {
                lus++;
                try {
                    String id = get(r, "id");
                    String name = get(r, "name");
                    if (id.isEmpty() || name.isEmpty()) { sansIdNom++; continue; }
                    if (!vus.add(id)) { doublons++; continue; }

                    long followers = (long) Math.max(0, num(get(r, "followers"), 0));
                    int popularity = (int) Math.min(100, Math.max(0, num(get(r, "popularity"), 0)));
                    List<String> genres = parseListe(get(r, "genres"));

                    w.printRecord(id, followers, String.join("|", genres), name,
                            popularity, genres.size());
                    ecrits++;
                } catch (Exception e) { erreurs++; }
            }
        }
        rapport.add("artists : lus=" + lus + ", écrits=" + ecrits
                + ", sans id/nom=" + sansIdNom + ", doublons=" + doublons
                + ", erreurs=" + erreurs);
    }

    // ----------------------------------------------------------------- TRACKS
    private void nettoyerTracks(InputStream in, Path dest) throws IOException {
        long lus = 0, ecrits = 0, sansIdTitre = 0, doublons = 0, aberrants = 0, datesKo = 0, erreurs = 0;
        Set<String> vus = new HashSet<>();

        List<String> entete = new ArrayList<>(List.of(
                "id", "name", "popularity", "duration_ms", "explicit", "artists", "id_artists",
                "release_date", "danceability", "energy", "key", "loudness", "mode",
                "speechiness", "acousticness", "instrumentalness", "liveness", "valence",
                "tempo", "time_signature", "year", "decade", "duration_s"));

        try (CSVParser p = parser(in);
             CSVPrinter w = printer(dest, entete.toArray(new String[0]))) {

            for (CSVRecord r : p) {
                lus++;
                try {
                    String id = get(r, "id");
                    String name = get(r, "name");
                    if (id.isEmpty() || name.isEmpty()) { sansIdTitre++; continue; }
                    if (!vus.add(id)) { doublons++; continue; }

                    double popularity = num(get(r, "popularity"), Double.NaN);
                    double duration = num(get(r, "duration_ms"), Double.NaN);
                    double key = num(get(r, "key"), Double.NaN);
                    double mode = num(get(r, "mode"), Double.NaN);
                    double loudness = num(get(r, "loudness"), Double.NaN);
                    double tempo = num(get(r, "tempo"), Double.NaN);
                    double timeSig = num(get(r, "time_signature"), Double.NaN);
                    double explicit = num(get(r, "explicit"), 0);

                    boolean ok = duration > 0
                            && between(popularity, 0, 100)
                            && between(key, -1, 11)
                            && (mode == 0 || mode == 1)
                            && between(loudness, -60, 5)
                            && between(timeSig, 0, 7);
                    for (String c : AUDIO_0_1) ok &= between(num(get(r, c), Double.NaN), 0, 1);
                    if (!ok) { aberrants++; continue; }

                    LocalDate date = parseDate(get(r, "release_date"));
                    if (date == null) { datesKo++; continue; }
                    int year = date.getYear();

                    List<String> row = new ArrayList<>();
                    row.add(id);
                    row.add(name);
                    row.add(String.valueOf((int) popularity));
                    row.add(String.valueOf((long) duration));
                    row.add(String.valueOf(explicit > 0 ? 1 : 0));
                    row.add(String.join("|", parseListe(get(r, "artists"))));
                    row.add(String.join("|", parseListe(get(r, "id_artists"))));
                    row.add(date.toString());
                    row.add(get(r, "danceability"));
                    row.add(get(r, "energy"));
                    row.add(String.valueOf((int) key));
                    row.add(get(r, "loudness"));
                    row.add(String.valueOf((int) mode));
                    row.add(get(r, "speechiness"));
                    row.add(get(r, "acousticness"));
                    row.add(get(r, "instrumentalness"));
                    row.add(get(r, "liveness"));
                    row.add(get(r, "valence"));
                    row.add(tempo > 0 ? get(r, "tempo") : "");     // tempo <= 0 -> vide
                    row.add(String.valueOf((int) timeSig));
                    row.add(String.valueOf(year));
                    row.add(String.valueOf(year / 10 * 10));
                    row.add(String.format(Locale.ROOT, "%.1f", duration / 1000.0));

                    w.printRecord(row);
                    ecrits++;
                } catch (Exception e) { erreurs++; }
            }
        }
        rapport.add("tracks : lus=" + lus + ", écrits=" + ecrits
                + ", sans id/titre=" + sansIdTitre + ", doublons=" + doublons
                + ", valeurs aberrantes=" + aberrants + ", dates invalides=" + datesKo
                + ", erreurs=" + erreurs);
    }

    // ---------------------------------------------------------------- OUTILS
    private InputStream ouvrir(ZipFile zip, String nom) throws IOException {
        if (zip != null) {
            ZipEntry e = zip.getEntry(nom);
            if (e == null) throw new FileNotFoundException(nom + " introuvable dans le zip");
            return zip.getInputStream(e);
        }
        return Files.newInputStream(Paths.get(input).resolve(nom));
    }

    private CSVParser parser(InputStream in) throws IOException {
        CSVFormat fmt = CSVFormat.DEFAULT.builder()
                .setHeader().setSkipHeaderRecord(true)
                .setIgnoreSurroundingSpaces(true)
                .build();
        return fmt.parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16));
    }

    private CSVPrinter printer(Path dest, String... entete) throws IOException {
        BufferedWriter bw = Files.newBufferedWriter(dest, StandardCharsets.UTF_8);
        return new CSVPrinter(bw, CSVFormat.DEFAULT.builder().setHeader(entete).build());
    }

    private String get(CSVRecord r, String col) {
        if (!r.isMapped(col) || !r.isSet(col)) return "";
        String v = r.get(col);
        return v == null ? "" : v.trim();
    }

    private double num(String s, double defaut) {
        if (s == null || s.isEmpty()) return defaut;
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return defaut; }
    }

    private boolean between(double v, double min, double max) {
        return !Double.isNaN(v) && v >= min && v <= max;
    }

    /** "['pop', "rock n' roll"]" -> [pop, rock n' roll] */
    private List<String> parseListe(String s) {
        List<String> res = new ArrayList<>();
        if (s == null || s.isEmpty()) return res;
        Matcher m = ITEM.matcher(s);
        while (m.find()) {
            String v = m.group(1) != null ? m.group(1) : m.group(2);
            if (!v.isBlank()) res.add(v.trim());
        }
        return res;
    }

    /** Formats acceptés : YYYY, YYYY-MM, YYYY-MM-DD */
    private LocalDate parseDate(String s) {
        try {
            return switch (s.length()) {
                case 4 -> LocalDate.of(Integer.parseInt(s), 1, 1);
                case 7 -> LocalDate.parse(s + "-01");
                case 10 -> LocalDate.parse(s);
                default -> null;
            };
        } catch (Exception e) { return null; }
    }
}
