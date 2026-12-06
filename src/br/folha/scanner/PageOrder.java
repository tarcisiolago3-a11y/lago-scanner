package br.folha.scanner;

import java.util.ArrayList;
import java.util.List;

final class PageOrder {
    static int[] parse(String text, int count) {
        List<Integer> pages = new ArrayList<>();
        for (String group : text.split(",", -1)) {
            String[] ends = group.trim().split("-", -1);
            if (ends.length > 2) throw new IllegalArgumentException();
            int first = Integer.parseInt(ends[0].trim());
            int last = ends.length == 2 ? Integer.parseInt(ends[1].trim()) : first;
            if (first < 1 || first > count || last < 1 || last > count) throw new IllegalArgumentException();
            for (int page = first; ; page += first < last ? 1 : -1) {
                pages.add(page - 1);
                if (page == last) break;
            }
        }
        return pages.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Páginas (1-based) que aparecem mais de uma vez na ordem, cada uma uma
     * só vez, na ordem da primeira repetição (1.55, E10: "1, 1, 2" passava
     * sem aviso e duplicava a página no PDF sem o usuário perceber).
     */
    static List<Integer> duplicates(int[] order) {
        List<Integer> repeated = new ArrayList<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        java.util.Set<Integer> added = new java.util.HashSet<>();
        for (int page : order) {
            if (!seen.add(page) && added.add(page)) repeated.add(page + 1);
        }
        return repeated;
    }
}
