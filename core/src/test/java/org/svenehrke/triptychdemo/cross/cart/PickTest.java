package org.svenehrke.triptychdemo.cross.cart;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PickTest {

	@ParameterizedTest
	@ValueSource(ints = {0, 1, 50})
	void parse_accepts_0_to_50_wanted(int wanted) {
		assertThat(Pick.parse("c1", "Apple", wanted)).isEqualTo(new Pick("c1", "Apple", wanted));
	}

	@Test
	void parse_names_every_violated_parameter() {
		var parsed = Pick.parse(" ", "", 51);

		assertThat(((ParsedPick.Invalid) parsed).messages()).containsExactly(
			"cartId: must not be blank", "productName: must not be blank", "wanted: must be less than or equal to 50");
	}

	@Test
	void parse_rejects_a_negative_quantity_and_a_too_long_cart_id() {
		var parsed = Pick.parse("c".repeat(65), "Apple", -1);

		assertThat(((ParsedPick.Invalid) parsed).messages()).containsExactly(
			"cartId: size must be between 0 and 64", "wanted: must be greater than or equal to 0");
	}

	@ParameterizedTest
	@ValueSource(strings = {"0", " 7 ", "+3", "50"})
	void parse_text_accepts_numbers(String wanted) {
		assertThat(Pick.parse("c1", "Apple", wanted)).isEqualTo(new Pick("c1", "Apple", Integer.parseInt(wanted.trim())));
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "1.5", "1234567890"})
	void parse_text_rejects_what_is_no_number(String wanted) {
		assertThat(((ParsedPick.Invalid) Pick.parse("c1", "Apple", wanted)).messages()).containsExactly("wanted: must be a number");
	}

	@Test
	void parse_text_applies_the_int_constraints_after_the_conversion() {
		assertThat(((ParsedPick.Invalid) Pick.parse("c1", "Apple", "-1")).messages())
			.containsExactly("wanted: must be greater than or equal to 0");
	}

	@Test
	void the_constructor_throws_for_invalid_data() {
		assertThatThrownBy(() -> new Pick("c1", "Apple", 51)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void a_raised_quantity_adds_demand_a_lowered_one_does_not() {
		var raised = new PickResult.Reserved(new CartLine("Apple", 2, 2), new CartLine("Apple", 5, 3), 0);
		var lowered = new PickResult.Reserved(new CartLine("Apple", 5, 3), new CartLine("Apple", 1, 1), 2);

		assertThat(raised.addedDemand()).isEqualTo(3);
		assertThat(raised.stockChanged()).isTrue();
		assertThat(lowered.addedDemand()).isZero();
		assertThat(lowered.stockChanged()).isTrue();
		assertThat(new PickResult.Reserved(new CartLine("Apple", 0, 0), new CartLine("Apple", 4, 0), 0).stockChanged())
			.as("nothing there to reserve").isFalse();
	}
}
