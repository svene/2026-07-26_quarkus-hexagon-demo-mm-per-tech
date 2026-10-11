package org.svenehrke.triptychdemo.cross.cart;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.lang.reflect.Constructor;
import java.util.Set;

import static org.svenehrke.triptychdemo.cross.validation.ConstructorValidation.declaredConstructor;
import static org.svenehrke.triptychdemo.cross.validation.ConstructorValidation.validateParameters;

/**
 * A customer puts {@code wanted} units of {@code productName} into cart {@code cartId}: the cart's quantity of the
 * product is <em>set</em> to it, not increased by it, so repeating a pick changes nothing. 0 takes the product out of
 * the cart again. The same limit per product as a purchase item ({@code PurchaseItem}).
 */
public record Pick(@NotBlank @Size(max = 64) String cartId, @NotBlank String productName, @Min(0) @Max(50) int wanted)
	implements ParsedPick {

	private static final Constructor<Pick> CANONICAL_CONSTRUCTOR =
		declaredConstructor(Pick.class, String.class, String.class, int.class);

	/**
	 * For trusted data only - throws {@link IllegalArgumentException} on a violation. Untrusted input must go through
	 * {@link #parse(String, String, int)}; enforced by {@code ArchitectureTest}.
	 */
	public Pick {
		var violations = validate(cartId, productName, wanted);
		if (!violations.isEmpty()) {
			throw new IllegalArgumentException(violations.iterator().next().getMessage());
		}
	}

	public static ParsedPick parse(String cartId, String productName, int wanted) {
		var violations = validate(cartId, productName, wanted);
		return violations.isEmpty() ? new Pick(cartId, productName, wanted) : new ParsedPick.Invalid(violations);
	}

	private static Set<ConstraintViolation<Pick>> validate(String cartId, String productName, int wanted) {
		return validateParameters(CANONICAL_CONSTRUCTOR, cartId, productName, wanted);
	}
}
