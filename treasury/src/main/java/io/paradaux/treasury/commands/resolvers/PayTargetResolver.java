package io.paradaux.treasury.commands.resolvers;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import io.paradaux.common.cache.RefreshingCache;
import io.paradaux.hibernia.framework.commander.spi.ParameterResolver;
import io.paradaux.hibernia.framework.platform.HiberniaScheduler;
import io.paradaux.treasury.model.economy.Account;
import io.paradaux.treasury.services.AccountService;
import io.paradaux.treasury.services.cache.OnlinePlayerRoster;
import net.minecraft.commands.CommandSourceStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/** Suggestion + binding resolver for {@code /pay <target>}. */
@Singleton
public class PayTargetResolver implements ParameterResolver<PayTarget> {

    private static final int MAX_SUGGESTIONS = 20;
    private static final long GOV_REFRESH_MS = 60_000L;
    private static final long GOV_HARD_TTL_MS = 600_000L;
    private static final Object GOV_KEY = new Object();

    private final OnlinePlayerRoster onlineRoster;
    private final RefreshingCache<Object, List<String>> govNames;

    @Inject
    public PayTargetResolver(AccountService accountService, OnlinePlayerRoster onlineRoster,
                             HiberniaScheduler scheduler) {
        this(
                accountService,
                onlineRoster,
                scheduler::runAsync,
                System::currentTimeMillis);
    }

    public PayTargetResolver(
            AccountService accountService, OnlinePlayerRoster onlineRoster, Executor executor, LongSupplier clock) {
        this.onlineRoster = onlineRoster;
        this.govNames = new RefreshingCache<>(
                ignored -> {
                    List<String> names = new ArrayList<>();
                    for (Account a : accountService.listGovernmentAccounts()) {
                        if (!a.isArchived() && a.getDisplayName() != null) names.add(a.getDisplayName());
                    }
                    return List.copyOf(names);
                },
                executor,
                clock,
                GOV_REFRESH_MS,
                GOV_HARD_TTL_MS,
                GOV_REFRESH_MS,
                1,
                e -> {});
    }

    @Override
    public Class<PayTarget> type() {
        return PayTarget.class;
    }

    @Override
    public Optional<PayTarget> resolve(String token, CommandSourceStack sender) {
        return Optional.of(new PayTarget(token));
    }

    @Override
    public List<String> suggestions(String prefix, CommandSourceStack sender) {
        String p = prefix.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>(onlineRoster.suggestions(prefix, MAX_SUGGESTIONS));
        for (String gov : governmentNames()) {
            if (gov.toLowerCase(Locale.ROOT).startsWith(p)) out.add(gov);
        }
        return out.size() > MAX_SUGGESTIONS ? out.subList(0, MAX_SUGGESTIONS) : out;
    }

    private List<String> governmentNames() {
        List<String> names = govNames.getAsync(GOV_KEY, List.of());
        return names == null ? List.of() : names;
    }
}
