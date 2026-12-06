package kwh.cofshop.global.retry;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

// 재시도 한도에 도달해 자동 처리에서 빠진 대상 수. 0보다 크면 운영 확인이 필요하다
@Component
@RequiredArgsConstructor
public class ScheduledRetryMetrics implements MeterBinder {

    private final ScheduledRetryService scheduledRetryService;

    @Override
    public void bindTo(MeterRegistry registry) {
        for (ScheduledRetryTask task : ScheduledRetryTask.values()) {
            Gauge.builder("scheduler.retry.exhausted", scheduledRetryService,
                            service -> service.countExhausted(task))
                    .description("재시도 한도에 도달해 운영 확인이 필요한 대상 수")
                    .tag("task", task.name())
                    .register(registry);
        }
    }
}
