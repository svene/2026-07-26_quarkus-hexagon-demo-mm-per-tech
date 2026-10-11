package org.svenehrke.triptychdemo.cross.cart;

import jakarta.validation.ConstraintViolation;

import java.util.List;
import java.util.Set;

/** Like {@code ParsedPurchaseItem}: a {@link Pick} is valid by construction, only the failure needs a type. */
public sealed interface ParsedPick permits Pick, ParsedPick.Invalid {

	record Invalid(Set<ConstraintViolation<Pick>> violations) implements ParsedPick {

		/**
		 * One message per violation, prefixed with its parameter, e.g. {@code "wanted: must be less than or equal to 50"};
		 * sorted, so the order is stable.
		 */
		public List<String> messages() {
			return violations.stream()
				.map(v -> parameterName(v) + ": " + v.getMessage())
				.sorted()
				.toList();
		}

		// The path ends with the constructor parameter's name (the build compiles with -parameters).
		private static String parameterName(ConstraintViolation<Pick> violation) {
			String path = violation.getPropertyPath().toString();
			return path.substring(path.lastIndexOf('.') + 1);
		}
	}
}
