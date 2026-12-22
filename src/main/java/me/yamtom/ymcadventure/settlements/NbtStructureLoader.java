package me.yamtom.ymcadventure.settlements;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Чистий Java-парсер стандартних GZIP-стиснутих Minecraft Structure {@code .nbt} файлів
 * (без NMS і без зовнішніх залежностей). Повністю тестується в JUnit без запуску Paper.
 * Підтримує 2-прохідне розміщення (несучі блоки -> залежні: факели, ліхтарі, двері, драбини, ліжка).
 */
public final class NbtStructureLoader {

    private static final Set<String> DEPENDENT_SUFFIXES = Set.of(
            "_torch", "torch", "_lantern", "lantern", "_door", "_bed", "ladder",
            "cobweb", "_banner", "_sign", "_gate", "wheat", "carrots", "potatoes",
            "scaffolding", "bell", "campfire", "redstone_wire", "lever", "_button", "_carpet"
    );

    public record PlacedBlock(int x, int y, int z, String blockState) {
        public String baseMaterialKey() {
            int i = blockState.indexOf('[');
            return i == -1 ? blockState : blockState.substring(0, i);
        }

        public boolean isDependent() {
            String key = baseMaterialKey();
            for (String suf : DEPENDENT_SUFFIXES) {
                if (key.endsWith(suf) || key.equals("minecraft:" + suf)) {
                    return true;
                }
            }
            return false;
        }
    }

    public record StructureData(
            int dataVersion,
            int sizeX,
            int sizeY,
            int sizeZ,
            List<PlacedBlock> blocks
    ) {
        /**
         * Повертає список блоків у порядку 2-прохідного будівництва:
         * спочатку суцільні блоки й очищення повітря, потім залежні елементи (двері, ліхтарі, ліжка).
         */
        public List<PlacedBlock> orderedForPlacement() {
            List<PlacedBlock> structural = new ArrayList<>();
            List<PlacedBlock> dependent = new ArrayList<>();
            for (PlacedBlock b : blocks) {
                if (b.isDependent()) {
                    dependent.add(b);
                } else {
                    structural.add(b);
                }
            }
            structural.sort(Comparator.comparingInt(PlacedBlock::y).thenComparingInt(PlacedBlock::x).thenComparingInt(PlacedBlock::z));
            dependent.sort(Comparator.comparingInt(PlacedBlock::y).thenComparingInt(PlacedBlock::x).thenComparingInt(PlacedBlock::z));
            List<PlacedBlock> combined = new ArrayList<>(structural.size() + dependent.size());
            combined.addAll(structural);
            combined.addAll(dependent);
            return combined;
        }

        public List<PlacedBlock> nonAirBlocks() {
            return blocks.stream()
                    .filter(b -> !"minecraft:air".equals(b.baseMaterialKey()))
                    .toList();
        }
    }

    private NbtStructureLoader() {}

    @SuppressWarnings("unchecked")
    public static StructureData load(InputStream rawStream) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(rawStream);
             DataInputStream in = new DataInputStream(gz)) {
            int rootType = in.readUnsignedByte();
            if (rootType != 10) {
                throw new IOException("Очікувався NBT TAG_Compound (10), отримано " + rootType);
            }
            readString(in); // root name
            Map<String, Object> root = readCompound(in);

            int dataVersion = ((Number) root.getOrDefault("DataVersion", 0)).intValue();
            List<Integer> size = (List<Integer>) root.get("size");
            if (size == null || size.size() != 3) {
                throw new IOException("Некоректне поле size у .nbt");
            }
            List<Map<String, Object>> paletteRaw = (List<Map<String, Object>>) root.getOrDefault("palette", List.of());
            List<String> palette = new ArrayList<>(paletteRaw.size());
            for (Map<String, Object> entry : paletteRaw) {
                String name = String.valueOf(entry.get("Name"));
                Object propsObj = entry.get("Properties");
                if (propsObj instanceof Map<?, ?> props && !props.isEmpty()) {
                    StringBuilder sb = new StringBuilder(name).append('[');
                    boolean first = true;
                    for (Map.Entry<?, ?> pe : props.entrySet()) {
                        if (!first) sb.append(',');
                        sb.append(pe.getKey()).append('=').append(pe.getValue());
                        first = false;
                    }
                    sb.append(']');
                    palette.add(sb.toString());
                } else {
                    palette.add(name);
                }
            }

            List<Map<String, Object>> blocksRaw = (List<Map<String, Object>>) root.getOrDefault("blocks", List.of());
            List<PlacedBlock> blocks = new ArrayList<>(blocksRaw.size());
            for (Map<String, Object> b : blocksRaw) {
                List<Integer> pos = (List<Integer>) b.get("pos");
                int stateIdx = ((Number) b.get("state")).intValue();
                if (stateIdx < 0 || stateIdx >= palette.size()) {
                    throw new IOException("Індекс palette поза межами: " + stateIdx);
                }
                blocks.add(new PlacedBlock(pos.get(0), pos.get(1), pos.get(2), palette.get(stateIdx)));
            }
            return new StructureData(dataVersion, size.get(0), size.get(1), size.get(2), List.copyOf(blocks));
        }
    }

    /**
     * Обертає координату блоку всередині шаблону на 0, 90, 180 або 270 градусів.
     */
    public static int[] rotatePos(int x, int z, int sx, int sz, int rotationDeg) {
        return switch (((rotationDeg % 360) + 360) % 360) {
            case 90 -> new int[]{sz - 1 - z, x};
            case 180 -> new int[]{sx - 1 - x, sz - 1 - z};
            case 270 -> new int[]{z, sx - 1 - x};
            default -> new int[]{x, z};
        };
    }

    private static Map<String, Object> readCompound(DataInputStream in) throws IOException {
        Map<String, Object> map = new LinkedHashMap<>();
        while (true) {
            int type = in.readUnsignedByte();
            if (type == 0) {
                return map;
            }
            String name = readString(in);
            map.put(name, readPayload(in, type));
        }
    }

    private static Object readPayload(DataInputStream in, int type) throws IOException {
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                int len = in.readInt();
                byte[] b = new byte[len];
                in.readFully(b);
                yield b;
            }
            case 8 -> readString(in);
            case 9 -> {
                int elemType = in.readUnsignedByte();
                int len = in.readInt();
                List<Object> list = new ArrayList<>(Math.max(0, len));
                for (int i = 0; i < len; i++) {
                    list.add(readPayload(in, elemType));
                }
                yield list;
            }
            case 10 -> readCompound(in);
            case 11 -> {
                int len = in.readInt();
                int[] arr = new int[len];
                for (int i = 0; i < len; i++) arr[i] = in.readInt();
                yield arr;
            }
            case 12 -> {
                int len = in.readInt();
                long[] arr = new long[len];
                for (int i = 0; i < len; i++) arr[i] = in.readLong();
                yield arr;
            }
            default -> throw new IOException("Невідомий NBT тип: " + type);
        };
    }

    private static String readString(DataInputStream in) throws IOException {
        int len = in.readUnsignedShort();
        byte[] bytes = new byte[len];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
