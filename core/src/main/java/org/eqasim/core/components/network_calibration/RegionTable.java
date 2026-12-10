package org.eqasim.core.components.network_calibration;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.index.strtree.STRtree;
import org.matsim.api.core.v01.network.Network;
import org.matsim.api.core.v01.network.Link;
import org.matsim.api.core.v01.Id;

/** Named metadata survives preprocessing. Geometry and its index do not. */
public final class RegionTable {
    public static final String GLOBAL = "global";
    public static final List<String> ROADS = List.of("motorway", "primary", "secondary", "tertiary", "residential");
    private final Map<String, Map<String,Object>> rows = new LinkedHashMap<>();
    private String file = "", python = "python";
    private String embeddedModel;
    public String embeddedModel() { return embeddedModel; }
    private Map<Id<Link>,String> classified = new HashMap<>();
    private static final ObjectMapper JSON = new ObjectMapper();

    public RegionTable() { rows.put(GLOBAL,new LinkedHashMap<>()); }
    public static String road(int category) { return ROADS.get(category-1); }
    public Set<String> names() { return Collections.unmodifiableSet(rows.keySet()); }
    public String region(Link link) { return classified.getOrDefault(link.getId(),GLOBAL); }
    public void releaseAssignments() { classified = Map.of(); }
    public boolean hasFile() { return !file.isBlank(); }
    public String extension() { return file.toLowerCase().endsWith("gpkg") ? ".gpkg" : ".parquet"; }
    public Double initial(String region,int category) { return number(region,road(category),null); }
    /** Optional finite numeric metadata used to round-trip feature-model coefficients. */
    public Double metadata(String region, String field) { return number(region, field, null); }
    public double minimum(String region,int category,boolean speed) { return number(region,road(category)+"_min",number(GLOBAL,road(category)+"_min",speed?0.5:0.0)); }
    public double maximum(String region,int category,boolean speed) { return number(region,road(category)+"_max",number(GLOBAL,road(category)+"_max",speed?1.3:0.25)); }
    private Double number(String region,String field,Double fallback) {
        Object value=rows.getOrDefault(region,Map.of()).get(field);
        if(value==null) return fallback;
        if(!(value instanceof Number n) || !Double.isFinite(n.doubleValue())) throw new IllegalArgumentException("Invalid region value: "+region+"."+field);
        return ((Number)value).doubleValue();
    }
    public static RegionTable load(String file,String python,String crs,Network network,boolean speed) {
        RegionTable table=new RegionTable();
        if(file.isBlank()) return table;
        if(!file.toLowerCase().matches(".*\\.(gpkg|parquet|geoparquet)$")) throw new IllegalArgumentException("regionsFile must be one GeoPackage or GeoParquet table");
        table.file=file;table.python=python;
        try {
            var document = JSON.readTree(table.run("read",crs,null));
            table.embeddedModel = document.hasNonNull("model") ? document.get("model").asText() : null;
            List<Map<String,Object>> source=JSON.convertValue(document.get("rows"),new TypeReference<>(){});
            Set<String> seen=new HashSet<>();
            STRtree index=new STRtree();
            for(Map<String,Object> row:source) {
                Object raw=row.get("name");
                if(!(raw instanceof String name)||name.isBlank()||name.contains(";")||name.contains("\n")||name.contains("\r")||!name.equals(name.trim())||!seen.add(name)) throw new IllegalArgumentException("Region names must be unique, nonblank and CSV-safe: "+raw);
                Object wkb=row.remove("wkb");
                Geometry geometry=wkb==null?null:new WKBReader().read(WKBReader.hexToBytes(wkb.toString()));
                if(name.equals(GLOBAL)) { if(geometry!=null) throw new IllegalArgumentException("global must have null geometry"); }
                else {
                    if(geometry==null || !(geometry instanceof Polygon || geometry instanceof MultiPolygon)||!geometry.isValid()) throw new IllegalArgumentException("Valid polygon required for "+name);
                    index.insert(geometry.getEnvelopeInternal(),Map.entry(name,geometry));
                }
                table.rows.put(name,row);
            }
            for(String name:table.names()) for(int c=1;c<=5;c++) {
                double min=table.minimum(name,c,speed),max=table.maximum(name,c,speed);
                Double initial=table.initial(name,c);
                if(min>max || (speed?min<=0:min<=-1) || initial!=null && (speed?initial<=0:initial<=-1)) throw new IllegalArgumentException("Invalid bounds/initial value for "+name+"/"+road(c));
            }
            index.build(); GeometryFactory factory=new GeometryFactory();
            for(Link link:network.getLinks().values()) {
                if(!link.getAllowedModes().contains("car")) continue;
                Point point=factory.createPoint(new Coordinate(link.getCoord().getX(),link.getCoord().getY()));
                String match=null;
                for(Object item:index.query(point.getEnvelopeInternal())) {
                    @SuppressWarnings("unchecked") var entry=(Map.Entry<String,Geometry>)item;
                    if(entry.getValue().covers(point)) {
                        if(match!=null) throw new IllegalArgumentException("Overlapping regions at link "+link.getId()+": "+match+", "+entry.getKey());
                        match=entry.getKey();
                    }
                }
                if(match!=null) table.classified.put(link.getId(),match);
            }
            return table;
        } catch(IOException|org.locationtech.jts.io.ParseException e) { throw new IllegalArgumentException("Cannot read region table "+file,e); }
    }
    public void write(String output,java.util.function.ToDoubleBiFunction<String,Integer> values,boolean speed) {
        write(output, values, speed, Map.of());
    }
    public void write(String output,java.util.function.ToDoubleBiFunction<String,Integer> values,boolean speed,
                      Map<String,Map<String,Double>> metadata) {
        write(output, values, speed, metadata, null);
    }
    public void write(String output,java.util.function.ToDoubleBiFunction<String,Integer> values,boolean speed,
                      Map<String,Map<String,Double>> metadata, String model) {
        if(!hasFile()) return;
        Map<String,Map<String,Double>> updates=new LinkedHashMap<>();
        for(String name:names()) {
            Map<String,Double> row=new LinkedHashMap<>();
            for(int c=1;c<=5;c++) { row.put(road(c),values.applyAsDouble(name,c)); row.put(road(c)+"_min",minimum(name,c,speed)); row.put(road(c)+"_max",maximum(name,c,speed)); }
            row.putAll(metadata.getOrDefault(name, Map.of()));
            updates.put(name,row);
        }
        Map<String,Object> document = new LinkedHashMap<>();
        document.put("rows", updates); document.put("model", model);
        try { run("write",output,JSON.writeValueAsBytes(document)); }
        catch(IOException e) { throw new UncheckedIOException(e); }
    }
    private String run(String operation,String target,byte[] input) throws IOException {
        Path script=Files.createTempFile("eqasim-regions-",".py"),errors=Files.createTempFile("eqasim-regions-",".log");
        try {
            try(InputStream resource=RegionTable.class.getResourceAsStream("/network_regions.py")) { Files.copy(Objects.requireNonNull(resource),script,StandardCopyOption.REPLACE_EXISTING); }
            Process process=new ProcessBuilder(python,script.toString(),operation,file,target).redirectError(errors.toFile()).start();
            try(var stdin=process.getOutputStream()) { if(input!=null) stdin.write(input); }
            String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
            try { if(process.waitFor()!=0) throw new IOException("Geo I/O requires GeoPandas and PyArrow in "+python+": "+Files.readString(errors)); }
            catch(InterruptedException e) { process.destroyForcibly();Thread.currentThread().interrupt();throw new IOException(e); }
            return output;
        } finally { Files.deleteIfExists(script);Files.deleteIfExists(errors); }
    }
}
