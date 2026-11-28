package kvdb.bench;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

class WorkloadTest {

    @Test
    void generationIsDeterministicAndIncludesEveryOperationType() {
        var first = Workload.generate(500, 40, 42L);
        var second = Workload.generate(500, 40, 42L);

        assertEquals(first, second);
        assertEquals(500, first.size());
        EnumSet<Workload.Type> types = EnumSet.noneOf(Workload.Type.class);
        first.forEach(operation -> types.add(operation.type()));
        assertEquals(EnumSet.allOf(Workload.Type.class), types);
        assertTrue(first.stream()
                .filter(operation -> operation.type() == Workload.Type.RANGE)
                .allMatch(operation -> operation.key().compareTo(operation.highKey()) <= 0));
    }

    @Test
    void generationRejectsInvalidSizes() {
        assertThrows(IllegalArgumentException.class, () -> Workload.generate(-1, 1, 1L));
        assertThrows(IllegalArgumentException.class, () -> Workload.generate(1, 0, 1L));
    }
}
