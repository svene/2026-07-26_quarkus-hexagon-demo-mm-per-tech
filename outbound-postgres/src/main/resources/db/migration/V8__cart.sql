-- The carts of the stores (cart-reservations): stock is reserved as it goes into the cart - taken off
-- stock.availableAmount at once - and sold at the checkout. A checked-out cart is kept for 30 minutes (without its
-- lines), so a repeated pick or checkout from Kafka is recognized; then it is deleted. App data: the admin reset
-- deletes the carts, like the purchases.

create table cart (
    locationId varchar(255) not null,
    cartId varchar(64) not null,
    status varchar(32) not null,
    updatedAt timestamp(6) with time zone not null,
    primary key (locationId, cartId)
);

create index cart_status_updated_at on cart (status, updatedAt);

-- reserved <= wanted: what the customer got of what they wanted.
create table cart_line (
    locationId varchar(255) not null,
    cartId varchar(64) not null,
    productName varchar(255) not null,
    wanted integer not null,
    reserved integer not null,
    primary key (locationId, cartId, productName),
    foreign key (locationId, cartId) references cart (locationId, cartId) on delete cascade
);
