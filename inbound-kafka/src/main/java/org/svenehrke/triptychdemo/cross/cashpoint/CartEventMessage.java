package org.svenehrke.triptychdemo.cross.cashpoint;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonTypeName;

/**
 * What a store's checkout system reports about one cart, keyed by {@code cartId} (so the picks of a cart arrive
 * before its checkout): {@code "type"} says which message it is. {@code storeId}: the store, e.g. {@code "bern"};
 * {@code cartId}: the checkout system's id of the cart. A message without a known {@code type} does not deserialize.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = CartEventMessage.ItemPicked.class, name = "ITEM_PICKED"),
    @JsonSubTypes.Type(value = CartEventMessage.CartCheckedOut.class, name = "CART_CHECKED_OUT")
})
public sealed interface CartEventMessage {

    String storeId();

    String cartId();

    /** A customer took {@code wanted} units of the product into the cart (sets the cart's quantity, 0 puts it back). */
    @JsonTypeName("ITEM_PICKED")
    record ItemPicked(String storeId, String cartId, String productName, Integer wanted) implements CartEventMessage {}

    /** The customer paid at a till. */
    @JsonTypeName("CART_CHECKED_OUT")
    record CartCheckedOut(String storeId, String cartId) implements CartEventMessage {}
}
