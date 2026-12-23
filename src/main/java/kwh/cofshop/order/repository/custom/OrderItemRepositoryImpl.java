package kwh.cofshop.order.repository.custom;

import com.querydsl.jpa.impl.JPAQueryFactory;
import kwh.cofshop.order.domain.OrderState;
import kwh.cofshop.order.domain.QOrder;
import kwh.cofshop.order.domain.QOrderItem;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class OrderItemRepositoryImpl implements OrderItemRepositoryCustom {

    private final JPAQueryFactory queryFactory;

    @Override
    public List<Long> getPopularItemIds(int limit) {
        QOrderItem orderItem = QOrderItem.orderItem;
        QOrder order = QOrder.order;

        return queryFactory
                .select(orderItem.item.id)
                .from(orderItem)
                .join(orderItem.order, order)
                .where(order.orderState.in(
                        OrderState.PAID,
                        OrderState.PREPARING_FOR_SHIPMENT,
                        OrderState.SHIPPING,
                        OrderState.DELIVERED,
                        OrderState.COMPLETED
                ))
                .groupBy(orderItem.item.id)
                .orderBy(orderItem.quantity.sum().desc())
                .limit(limit)
                .fetch();
    }
}
