package br.com.devleo.partecerta.recurring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/** O rodízio dos centavos calculado por trechos dá o mesmo que somar mês a mês, e não demora com datas longas. */
class RotationOffsetTest {

    @Test
    void porTrechosDaOMesmoQueMesAMes() {
        Random random = new Random(42);
        for (int round = 0; round < 2_000; round++) {
            YearMonth first = YearMonth.of(2020, 1).plusMonths(random.nextInt(24));
            int n = 1 + random.nextInt(5);
            List<YearMonth> froms = new ArrayList<>();
            List<Long> cents = new ArrayList<>();
            YearMonth from = first.minusMonths(random.nextInt(3));
            for (int i = 0, count = 1 + random.nextInt(4); i < count; i++) {
                froms.add(from);
                cents.add(100L + random.nextInt(5_000));
                from = from.plusMonths(1 + random.nextInt(18));
            }
            YearMonth month = first.plusMonths(random.nextInt(80));
            assertThat(RecurringCharge.rotationOffset(froms, cents, first, month, n))
                    .isEqualTo(bruteForce(froms, cents, first, month, n));
        }
    }

    @Test
    void mesMuitoDistanteNaoPercorreCadaMes() {
        long start = System.nanoTime();
        RecurringCharge.rotationOffset(List.of(YearMonth.of(2000, 1)), List.of(1001L), YearMonth.of(2000, 1),
                YearMonth.of(999_999, 12), 3);
        assertThat(System.nanoTime() - start).isLessThan(50_000_000L);
    }

    private static long bruteForce(List<YearMonth> froms, List<Long> cents, YearMonth first, YearMonth month, int n) {
        long offset = 0;
        for (YearMonth m = first; m.isBefore(month); m = m.plusMonths(1)) {
            long amount = cents.getFirst();
            for (int i = 0; i < froms.size(); i++) {
                if (!froms.get(i).isAfter(m)) {
                    amount = cents.get(i);
                }
            }
            offset += amount % n;
        }
        return offset % n;
    }
}
