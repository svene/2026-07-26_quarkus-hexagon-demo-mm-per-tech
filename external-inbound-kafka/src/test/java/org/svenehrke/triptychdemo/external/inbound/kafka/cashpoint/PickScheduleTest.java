package org.svenehrke.triptychdemo.external.inbound.kafka.cashpoint;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.SplittableRandom;

import static org.assertj.core.api.Assertions.assertThat;

class PickScheduleTest {

    private static final Instant START = Instant.parse("2026-10-11T00:00:00Z");
    private static final Instant DONE_SHOPPING = START.plusSeconds(2);
    private static final List<BasketItem> BASKET = List.of(
        new BasketItem("Apple", 2), new BasketItem("Milk", 1), new BasketItem("Bread", 1));

    @Test
    void the_picks_are_spread_over_the_shopping_time() {
        var schedule = new PickSchedule();
        schedule.plan("bern", "c1", BASKET, START, DONE_SHOPPING, new SplittableRandom(42));

        assertThat(schedule.due(START.minusMillis(1))).isEmpty();
        var due = schedule.due(DONE_SHOPPING);
        assertThat(due).extracting(p -> p.item().productName()).containsExactlyInAnyOrder("Apple", "Milk", "Bread");
        assertThat(due).allSatisfy(p -> assertThat(p.at()).isBetween(START, DONE_SHOPPING));
        assertThat(due).extracting(PickSchedule.Planned::at).isSorted();
        assertThat(schedule.due(DONE_SHOPPING.plus(Duration.ofHours(1)))).as("sent once").isEmpty();
    }

    @Test
    void the_checkout_returns_the_carts_picks_not_sent_yet() {
        var schedule = new PickSchedule();
        schedule.plan("bern", "c1", BASKET, START, DONE_SHOPPING, new SplittableRandom(42));
        schedule.plan("bern", "c2", List.of(new BasketItem("Eggs", 1)), START, DONE_SHOPPING, new SplittableRandom(7));

        var checkout = schedule.checkout("c1");

        assertThat(checkout.hadPicks()).isTrue();
        assertThat(checkout.remaining()).extracting(PickSchedule.Planned::cartId).containsOnly("c1").hasSize(3);
        assertThat(schedule.due(DONE_SHOPPING)).extracting(PickSchedule.Planned::cartId).containsExactly("c2");
    }

    @Test
    void a_cart_nothing_went_into_had_no_picks() {
        var schedule = new PickSchedule();
        schedule.plan("bern", "c1", List.of(), START, DONE_SHOPPING, new SplittableRandom(42));

        assertThat(schedule.checkout("c1").hadPicks()).isFalse();
        assertThat(schedule.checkout("unknown").hadPicks()).isFalse();
    }

    @Test
    void the_picks_of_a_checked_out_cart_are_forgotten() {
        var schedule = new PickSchedule();
        schedule.plan("bern", "c1", BASKET, START, DONE_SHOPPING, new SplittableRandom(42));
        schedule.due(DONE_SHOPPING);

        assertThat(schedule.checkout("c1").remaining()).isEmpty();
        assertThat(schedule.checkout("c1").hadPicks()).as("a second checkout").isFalse();
    }
}
