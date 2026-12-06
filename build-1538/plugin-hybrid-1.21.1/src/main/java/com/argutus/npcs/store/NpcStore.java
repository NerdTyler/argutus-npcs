package com.argutus.npcs.store;

import com.argutus.npcs.model.NpcRecord;
import org.bukkit.configuration.file.YamlConfiguration;
import java.io.File; import java.io.IOException;
import java.util.*;

/** YAML persistence for NpcRecords (round-trip logic lives in NpcRecord.toMap/fromMap, unit-tested). */
public final class NpcStore {
    private final File file;
    public NpcStore(File dataFolder){ this.file=new File(dataFolder, "npcs.yml"); }
    public List<NpcRecord> load(){
        List<NpcRecord> out=new ArrayList<>();
        if (!file.exists()) return out;
        YamlConfiguration y=YamlConfiguration.loadConfiguration(file);
        List<Map<?,?>> raw=y.getMapList("npcs");
        for (Map<?,?> entry: raw){
            Map<String,Object> m=new LinkedHashMap<>();
            entry.forEach((k,v)->m.put(String.valueOf(k), v));
            out.add(NpcRecord.fromMap(m));
        }
        return out;
    }
    public void save(List<NpcRecord> records) throws IOException {
        YamlConfiguration y=new YamlConfiguration();
        List<Map<String,Object>> raw=new ArrayList<>();
        for (NpcRecord r: records) raw.add(r.toMap());
        y.set("npcs", raw); AtomicFiles.saveYaml(y, file);
    }
}
