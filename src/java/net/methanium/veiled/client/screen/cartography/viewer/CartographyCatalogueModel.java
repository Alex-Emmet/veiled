package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.client.screen.*;

import java.util.*;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.network.view.cartography.CartographyCatalogueEntry;

/** Only explicit preview choices can override the room's pinned version in a family row. */
public final class CartographyCatalogueModel {
    private List<CartographyCatalogueEntry> entries=List.of();
    private final Map<MapFamilyKey,String> choices=new HashMap<>();
    public void update(List<CartographyCatalogueEntry> entries){
        this.entries=List.copyOf(entries);
        choices.entrySet().removeIf(choice -> entries.stream().noneMatch(e -> Objects.equals(e.family(),choice.getKey()) && e.id().equals(choice.getValue())));
    }
    public List<CartographyCatalogueEntry> versions(CartographyCatalogueEntry entry){
        return entry.family()==null?List.of(entry):entries.stream().filter(e -> entry.family().equals(e.family()))
            .sorted(Comparator.comparingLong(CartographyCatalogueEntry::publicationSequence).reversed()).toList();
    }
    public List<CartographyCatalogueEntry> rows(String query){
        var families=new LinkedHashMap<Object,List<CartographyCatalogueEntry>>();
        for(var entry:entries)families.computeIfAbsent(entry.family()==null?entry.id():entry.family(),ignored -> new ArrayList<>()).add(entry);
        var result=new ArrayList<CartographyCatalogueEntry>();
        for(var versions:families.values()){
            var chosen=versions.stream().filter(e -> e.id().equals(choices.get(e.family()))).findFirst()
                .or(() -> versions.stream().filter(CartographyCatalogueEntry::selected).findFirst())
                .orElseGet(() -> versions.stream().max(Comparator.comparing(CartographyCatalogueEntry::compatible)
                    .thenComparing(CartographyCatalogueEntry::preferred).thenComparingLong(CartographyCatalogueEntry::publicationSequence)).orElseThrow());
            if(chosen.displayName().toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))result.add(chosen);
        }
        return List.copyOf(result);
    }
    public void nextVersion(CartographyCatalogueEntry current){
        var versions=versions(current);
        if(current.family()!=null)choices.put(current.family(),versions.get((versions.indexOf(current)+1)%versions.size()).id());
    }
}
