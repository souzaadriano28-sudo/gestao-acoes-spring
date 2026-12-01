package com.trabalho.gestao_acoes.services;

import com.trabalho.gestao_acoes.domains.Acao;
import com.trabalho.gestao_acoes.domains.PosicaoCarteira;
import com.trabalho.gestao_acoes.domains.Transacao;
import com.trabalho.gestao_acoes.domains.dtos.portfolio.*;
import com.trabalho.gestao_acoes.domains.enums.Availability;
import com.trabalho.gestao_acoes.domains.enums.TipoTransacao;
import com.trabalho.gestao_acoes.repositories.PosicaoCarteiraRepository;
import com.trabalho.gestao_acoes.repositories.TransacaoRepository;
import com.trabalho.gestao_acoes.services.exceptions.BusinessException;
import com.trabalho.gestao_acoes.services.ports.ExchangeRate;
import com.trabalho.gestao_acoes.services.ports.ExchangeRatePort;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class PortfolioReadService {
    private static final String PRESENTATION_CURRENCY = "BRL";
    private static final Sort POSITION_SORT = Sort.by("acao.ticker").ascending().and(Sort.by("corretora.razaoSocial").ascending()).and(Sort.by("id").ascending());
    private static final Sort MOVEMENT_SORT = Sort.by("dataHora").descending().and(Sort.by("id").descending());
    private final PosicaoCarteiraRepository positions;
    private final TransacaoRepository transactions;
    private final com.trabalho.gestao_acoes.repositories.PortfolioRepository portfolios;
    private final SecurityUtils securityUtils;
    private final ExchangeRatePort exchangeRates;
    private final Clock clock;
    private final Duration quoteFreshness;
    private final Duration exchangeFreshness;
    private final ZoneId legacyZone;

    public PortfolioReadService(PosicaoCarteiraRepository positions, TransacaoRepository transactions,
            com.trabalho.gestao_acoes.repositories.PortfolioRepository portfolios, SecurityUtils securityUtils,
            ExchangeRatePort exchangeRates, Clock clock,
            @Value("${app.portfolio.quote-freshness:PT30M}") Duration quoteFreshness,
            @Value("${app.portfolio.exchange-freshness:PT36H}") Duration exchangeFreshness,
            @Value("${app.portfolio.legacy-server-zone:America/Sao_Paulo}") String legacyZone) {
        this.positions = positions;
        this.transactions = transactions;
        this.portfolios = portfolios;
        this.securityUtils = securityUtils;
        this.exchangeRates = exchangeRates;
        this.clock = clock;
        this.quoteFreshness = positive(quoteFreshness, "quote freshness");
        this.exchangeFreshness = positive(exchangeFreshness, "exchange freshness");
        this.legacyZone = ZoneId.of(legacyZone);
    }

    private Long defaultPortfolioId() {
        return portfolios.findFirstByOwnerIdOrderByIdAsc(securityUtils.currentOwnerId())
                .orElseThrow(() -> new BusinessException("PORTFOLIO_NOT_FOUND", "Carteira padrão não encontrada.")).getId();
    }

    public PageDTO<DetailedPositionDTO> detailedPositions(int page, int size, String market, Long brokerId) {
        validatePage(page, size);
        String canonicalMarket = market == null || market.isBlank() ? null : Identifiers.mercado(market);
        if (brokerId != null && brokerId <= 0) throw validation("Corretora deve ser positiva.");
        Page<DetailedPositionDTO> result = positions.findDetailed(defaultPortfolioId(), canonicalMarket, brokerId, PageRequest.of(page, size, POSITION_SORT)).map(this::position);
        return PageDTO.from(result);
    }

    public PageDTO<MovementDTO> movements(int page, int size, String type, String ticker, Long brokerId,
            OffsetDateTime from, OffsetDateTime to) {
        validatePage(page, size);
        TipoTransacao parsedType = parseType(type);
        String canonicalTicker = ticker == null || ticker.isBlank() ? null : Identifiers.ticker(ticker);
        if (brokerId != null && brokerId <= 0) throw validation("Corretora deve ser positiva.");
        if (from != null && to != null && from.isAfter(to)) throw validation("Período inicial deve anteceder o final.");
        LocalDateTime localFrom = from == null ? null : from.atZoneSameInstant(legacyZone).toLocalDateTime();
        LocalDateTime localTo = to == null ? null : to.atZoneSameInstant(legacyZone).toLocalDateTime();
        return PageDTO.from(transactions.findMovements(defaultPortfolioId(), parsedType, canonicalTicker, brokerId, localFrom, localTo,
                PageRequest.of(page, size, MOVEMENT_SORT)).map(this::movement));
    }

    @Transactional
    public DashboardDTO dashboard() {
        Instant asOf = clock.instant();
        Long portfolioId = defaultPortfolioId();
        List<PosicaoCarteira> entities = positions.findAllDetailed(portfolioId);
        List<DetailedPositionDTO> details = entities.stream().map(this::position).toList();
        List<MovementDTO> recent = transactions.findMovements(portfolioId, null, null, null, null, null,
                PageRequest.of(0, 5, MOVEMENT_SORT)).map(this::movement).getContent();
        if (entities.isEmpty()) {
            MoneyMetricDTO zero = MoneyMetricDTO.available(new BigDecimal("0.00"), PRESENTATION_CURRENCY);
            return new DashboardDTO(asOf, PRESENTATION_CURRENCY, 0, zero, zero, zero,
                    PercentageMetricDTO.unavailable("RESULT_PERCENTAGE_NOT_APPLICABLE_TO_EMPTY_PORTFOLIO"),
                    details, recent, List.of(), unavailableExchange("NOT_REQUIRED_FOR_EMPTY_PORTFOLIO"), List.of());
        }


        boolean needsUsd = entities.stream().anyMatch(p -> "USD".equals(p.getAcao().getMoeda()));
        ExchangeState exchange = exchangeState(needsUsd);
        List<CurrencySummaryDTO> nativeSummaries = nativeSummaries(details);
        BigDecimal totalCost = BigDecimal.ZERO;
        BigDecimal totalMarket = BigDecimal.ZERO;
        boolean costComplete = true;
        boolean marketComplete = true;
        boolean costStale = exchange.dto().availability() == Availability.STALE;
        boolean marketStale = costStale;
        for (int i = 0; i < entities.size(); i++) {
            PosicaoCarteira entity = entities.get(i);
            DetailedPositionDTO detail = details.get(i);
            BigDecimal rate = "BRL".equals(entity.getAcao().getMoeda()) ? BigDecimal.ONE : exchange.usableRate();
            if (rate == null) {
                costComplete = false;
                marketComplete = false;
                continue;
            }
            BigDecimal nativeCost = entity.getPrecoMedio().multiply(BigDecimal.valueOf(entity.getQuantidadeTotal()));
            totalCost = totalCost.add(nativeCost.multiply(rate));
            if (detail.marketValue().availability() == Availability.UNAVAILABLE || detail.marketValue().value() == null) marketComplete = false;
            else {
                if (detail.marketValue().availability() == Availability.STALE) marketStale = true;
                totalMarket = totalMarket.add(detail.marketValue().value().multiply(rate));
            }
        }
        MoneyMetricDTO cost = costComplete ? moneyWithFreshness(MoneyPolicy.total(totalCost), costStale)
                : MoneyMetricDTO.unavailable(PRESENTATION_CURRENCY, "EXCHANGE_RATE_UNAVAILABLE");
        MoneyMetricDTO patrimony = marketComplete ? moneyWithFreshness(MoneyPolicy.total(totalMarket), marketStale)
                : MoneyMetricDTO.unavailable(PRESENTATION_CURRENCY, "QUOTE_OR_EXCHANGE_UNAVAILABLE");
        MoneyMetricDTO result = costComplete && marketComplete
                ? moneyWithFreshness(MoneyPolicy.total(totalMarket.subtract(totalCost)), marketStale)
                : MoneyMetricDTO.unavailable(PRESENTATION_CURRENCY, "DEPENDENT_TOTAL_UNAVAILABLE");
        PercentageMetricDTO percentage = result.availability() == Availability.AVAILABLE && totalCost.signum() > 0
                ? PercentageMetricDTO.available(totalMarket.subtract(totalCost).multiply(new BigDecimal("100"))
                        .divide(totalCost, 4, RoundingMode.HALF_UP))
                : result.availability() == Availability.STALE && totalCost.signum() > 0
                    ? new PercentageMetricDTO(Availability.STALE, totalMarket.subtract(totalCost).multiply(new BigDecimal("100"))
                        .divide(totalCost, 4, RoundingMode.HALF_UP), "QUOTE_FRESHNESS_EXCEEDED")
                    : PercentageMetricDTO.unavailable("DEPENDENT_TOTAL_UNAVAILABLE");
        List<QuoteProvenanceDTO> sources = details.stream().map(DetailedPositionDTO::quoteProvenance).distinct().toList();
        return new DashboardDTO(asOf, PRESENTATION_CURRENCY, entities.size(), patrimony, cost, result,
                percentage, details, recent, sources, exchange.dto(), nativeSummaries);
    }

    private List<CurrencySummaryDTO> nativeSummaries(List<DetailedPositionDTO> details) {
        Map<String, List<DetailedPositionDTO>> byCurrency = new TreeMap<>();
        for (DetailedPositionDTO detail : details) byCurrency.computeIfAbsent(detail.nativeCurrency(), ignored -> new ArrayList<>()).add(detail);
        return byCurrency.entrySet().stream().map(entry -> nativeSummary(entry.getKey(), entry.getValue())).toList();
    }

    private CurrencySummaryDTO nativeSummary(String currency, List<DetailedPositionDTO> values) {
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal market = BigDecimal.ZERO;
        boolean marketAvailable = true;
        boolean stale = false;
        for (DetailedPositionDTO detail : values) {
            cost = cost.add(detail.cost().value());
            if (detail.marketValue().value() == null || detail.marketValue().availability() == Availability.UNAVAILABLE) {
                marketAvailable = false;
            } else {
                market = market.add(detail.marketValue().value());
                stale |= detail.marketValue().availability() == Availability.STALE;
            }
        }
        MoneyMetricDTO nativeCost = MoneyMetricDTO.available(MoneyPolicy.total(cost), currency);
        if (!marketAvailable) return new CurrencySummaryDTO(currency,
                MoneyMetricDTO.unavailable(currency, "QUOTE_UNAVAILABLE"), nativeCost,
                MoneyMetricDTO.unavailable(currency, "DEPENDENT_TOTAL_UNAVAILABLE"),
                PercentageMetricDTO.unavailable("DEPENDENT_TOTAL_UNAVAILABLE"));
        BigDecimal totalMarket = MoneyPolicy.total(market);
        BigDecimal result = MoneyPolicy.total(market.subtract(cost));
        MoneyMetricDTO nativeMarket = stale ? MoneyMetricDTO.stale(totalMarket, currency, "QUOTE_FRESHNESS_EXCEEDED") : MoneyMetricDTO.available(totalMarket, currency);
        MoneyMetricDTO nativeResult = stale ? MoneyMetricDTO.stale(result, currency, "QUOTE_FRESHNESS_EXCEEDED") : MoneyMetricDTO.available(result, currency);
        PercentageMetricDTO percentage = cost.signum() > 0
                ? new PercentageMetricDTO(stale ? Availability.STALE : Availability.AVAILABLE,
                        market.subtract(cost).multiply(new BigDecimal("100")).divide(cost, 4, RoundingMode.HALF_UP),
                        stale ? "QUOTE_FRESHNESS_EXCEEDED" : null)
                : PercentageMetricDTO.unavailable("RESULT_PERCENTAGE_NOT_APPLICABLE");
        return new CurrencySummaryDTO(currency, nativeMarket, nativeCost, nativeResult, percentage);
    }

    private DetailedPositionDTO position(PosicaoCarteira p) {
        String currency = requireCurrency(p.getAcao().getMoeda());
        BigDecimal average = p.getPrecoMedio();
        BigDecimal costValue = MoneyPolicy.total(average.multiply(BigDecimal.valueOf(p.getQuantidadeTotal())));
        QuoteProvenanceDTO provenance = quoteProvenance(p.getAcao());
        MoneyMetricDTO currentQuote;
        MoneyMetricDTO market;
        MoneyMetricDTO result;
        PercentageMetricDTO percentage;
        if (provenance.availability() == Availability.UNAVAILABLE) {
            currentQuote = MoneyMetricDTO.unavailable(currency, provenance.reason());
            market = MoneyMetricDTO.unavailable(currency, provenance.reason());
            result = MoneyMetricDTO.unavailable(currency, provenance.reason());
            percentage = PercentageMetricDTO.unavailable(provenance.reason());
        } else {
            BigDecimal quote = p.getAcao().getCotacaoAtual();
            BigDecimal marketValue = MoneyPolicy.total(quote.multiply(BigDecimal.valueOf(p.getQuantidadeTotal())));
            if (provenance.availability() == Availability.STALE) {
                currentQuote = MoneyMetricDTO.stale(quote, currency, provenance.reason());
                market = MoneyMetricDTO.stale(marketValue, currency, provenance.reason());
                result = MoneyMetricDTO.stale(MoneyPolicy.total(marketValue.subtract(costValue)), currency, provenance.reason());
                percentage = new PercentageMetricDTO(Availability.STALE,
                        marketValue.subtract(costValue).multiply(new BigDecimal("100")).divide(costValue, 4, RoundingMode.HALF_UP),
                        "QUOTE_FRESHNESS_EXCEEDED");
            } else {
                currentQuote = MoneyMetricDTO.available(quote, currency);
                market = MoneyMetricDTO.available(marketValue, currency);
                result = MoneyMetricDTO.available(MoneyPolicy.total(marketValue.subtract(costValue)), currency);
                percentage = PercentageMetricDTO.available(marketValue.subtract(costValue).multiply(new BigDecimal("100")).divide(costValue, 4, RoundingMode.HALF_UP));
            }
        }
        return new DetailedPositionDTO(p.getId(), p.getAcao().getId(), p.getAcao().getTicker(), p.getAcao().getNomeEmpresa(), p.getAcao().getMercado(),
                p.getCorretora().getId(), p.getCorretora().getRazaoSocial(), p.getQuantidadeTotal(), currency,
                MoneyMetricDTO.available(average, currency), MoneyMetricDTO.available(costValue, currency),
                currentQuote, market, result, percentage, MoneyMetricDTO.available(p.getResultadoRealizado(), currency), provenance);
    }

    private QuoteProvenanceDTO quoteProvenance(Acao asset) {
        String currency = requireCurrency(asset.getMoeda());
        if (asset.getCotacaoAtual() == null || asset.getCotacaoAtual().signum() <= 0
                || asset.getQuoteProvider() == null || asset.getQuoteProvider().isBlank()
                || asset.getQuoteSourceType() == null || asset.getQuoteReferenceAt() == null || asset.getQuoteFetchedAt() == null
                || asset.getQuoteReferenceKind() == null || asset.getQuoteReferenceAt().isAfter(asset.getQuoteFetchedAt())
                || asset.getQuoteFetchedAt().isAfter(clock.instant())) {
            return new QuoteProvenanceDTO(Availability.UNAVAILABLE, asset.getQuoteSourceType(), asset.getQuoteProvider(),
                    asset.getQuoteReferenceAt(), asset.getQuoteFetchedAt(), asset.getQuoteReferenceKind(), currency,
                    "QUOTE_PROVENANCE_UNAVAILABLE");
        }
        boolean stale = asset.getQuoteReferenceAt().plus(quoteFreshness).isBefore(clock.instant());
        return new QuoteProvenanceDTO(stale ? Availability.STALE : Availability.AVAILABLE,
                asset.getQuoteSourceType(), asset.getQuoteProvider(), asset.getQuoteReferenceAt(), asset.getQuoteFetchedAt(),
                asset.getQuoteReferenceKind(), currency, stale ? "QUOTE_FRESHNESS_EXCEEDED" : null);
    }

    private MovementDTO movement(Transacao t) {
        String currency = requireCurrency(t.getAcao().getMoeda());
        QuoteProvenanceDTO absentHistory = new QuoteProvenanceDTO(Availability.UNAVAILABLE, null, null, null, null,
                null, currency, "HISTORICAL_QUOTE_PROVENANCE_NOT_RECORDED");
        return new MovementDTO(t.getId(), t.getTipo().name(), t.getAcao().getId(), t.getAcao().getTicker(),
                t.getAcao().getMercado(), t.getCorretora().getId(), t.getCorretora().getRazaoSocial(), t.getQuantidade(),
                MoneyMetricDTO.available(t.getPrecoUnitario(), currency),
                t.getDataHora().atZone(legacyZone).toOffsetDateTime(), "LEGACY_SERVER_ZONE:" + legacyZone, absentHistory);
    }

    private ExchangeState exchangeState(boolean required) {
        if (!required) return new ExchangeState(null, unavailableExchange("NOT_REQUIRED_FOR_SINGLE_CURRENCY_PORTFOLIO"));
        Optional<ExchangeRate> found;
        try { found = exchangeRates.find("USD", "BRL"); }
        catch (RuntimeException ex) { return new ExchangeState(null, unavailableExchange("EXCHANGE_PROVIDER_FAILURE")); }
        if (found.isEmpty()) return new ExchangeState(null, unavailableExchange("EXCHANGE_RATE_UNAVAILABLE"));
        ExchangeRate rate = found.get();
        boolean invalid = !"USD".equals(rate.baseCurrency()) || !"BRL".equals(rate.quoteCurrency())
                || rate.fetchedAt().isAfter(clock.instant());
        if (invalid) return new ExchangeState(null, unavailableExchange("EXCHANGE_RATE_INVALID"));
        boolean stale = rate.referenceAt().plus(exchangeFreshness).isBefore(clock.instant());
        Availability availability = stale ? Availability.STALE : Availability.AVAILABLE;
        ExchangeProvenanceDTO dto = new ExchangeProvenanceDTO(availability, rate.baseCurrency(), rate.quoteCurrency(),
                rate.rate(), rate.sourceType(), rate.provider(), rate.referenceAt(), rate.fetchedAt(), rate.referenceKind(),
                stale ? "EXCHANGE_FRESHNESS_EXCEEDED" : null);
        return new ExchangeState(rate.rate(), dto);
    }

    private static ExchangeProvenanceDTO unavailableExchange(String reason) {
        return new ExchangeProvenanceDTO(Availability.UNAVAILABLE, "USD", "BRL", null, null, null, null, null, null, reason);
    }
    private static MoneyMetricDTO moneyWithFreshness(BigDecimal value, boolean stale) {
        return stale ? MoneyMetricDTO.stale(value, PRESENTATION_CURRENCY, "QUOTE_FRESHNESS_EXCEEDED")
                : MoneyMetricDTO.available(value, PRESENTATION_CURRENCY);
    }
    private static Duration positive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) throw new IllegalArgumentException(name + " must be positive");
        return value;
    }
    private static String requireCurrency(String value) {
        try { return Currency.getInstance(value).getCurrencyCode(); }
        catch (RuntimeException ex) { throw validation("Moeda ISO inválida no dado persistido."); }
    }
    private static void validatePage(int page, int size) {
        if (page < 0 || size < 1 || size > 100) throw validation("Página deve ser >= 0 e tamanho entre 1 e 100.");
    }
    private static TipoTransacao parseType(String value) {
        if (value == null || value.isBlank()) return null;
        try { return TipoTransacao.valueOf(value.trim().toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException ex) { throw validation("Tipo deve ser COMPRA ou VENDA."); }
    }
    private static BusinessException validation(String message) { return new BusinessException("VALIDATION_ERROR", message); }
    private record ExchangeState(BigDecimal usableRate, ExchangeProvenanceDTO dto) {}
}
