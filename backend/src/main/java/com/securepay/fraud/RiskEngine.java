package com.securepay.fraud;

import com.securepay.ledger.Money;
import com.securepay.config.SecurePayProperties;
import com.securepay.fraud.FraudRuleService.Rules;
import com.securepay.fraud.RiskModels.MlPrediction;
import com.securepay.fraud.RiskModels.ModelReason;
import com.securepay.fraud.RiskModels.RiskContext;
import com.securepay.fraud.RiskModels.RiskResult;
import com.securepay.fraud.RiskModels.RiskSignal;
import com.securepay.model.BankTransaction;
import com.securepay.model.BankTransaction.Status;
import com.securepay.model.BankTransaction.Type;
import com.securepay.model.FraudRule;
import com.securepay.model.RiskLevel;
import com.securepay.repository.BankTransactionRepository;
import com.securepay.repository.BeneficiaryRepository;
import com.securepay.service.DeviceService;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.LocalTime;
import java.util.*;

/**
 * Hybrid risk assessment.
 *
 * Layer 1 (rules) and layer 2 (behaviour) each add points with a human-readable reason.
 * Layer 3 (ML) can add up to ML_MODEL.points more. ML can only raise the score, never lower it,
 * and mandatory checks (frozen account, insufficient funds, limits) run before this engine is reached at all.
 */
@Component
public class RiskEngine {

    private static final Set<Type> OUTGOING =
            EnumSet.of(Type.TRANSFER, Type.WITHDRAWAL, Type.BILL_PAYMENT, Type.MERCHANT_PAYMENT);
    private static final Set<Status> LIVE = EnumSet.of(Status.COMPLETED, Status.PENDING_VERIFICATION, Status.HELD);
    private static final Set<Status> LIVE_OR_DECLINED =
            EnumSet.of(Status.COMPLETED, Status.PENDING_VERIFICATION, Status.HELD, Status.DECLINED);
    private static final Set<Status> FAILED = EnumSet.of(Status.FAILED, Status.DECLINED);
    private static final int HISTORY_SIZE = 20;
    private static final int MIN_HISTORY = 3;
    /** Small payments are never "unusually large", whatever the average. */
    private static final BigDecimal LARGE_AMOUNT_FLOOR = new BigDecimal("1000");
    /** The model's top reasons are recorded only when it flags the payment or is at least this sure. */
    private static final double MODEL_REASON_MIN_PROBABILITY = 0.10;

    private final FraudRuleService ruleService;
    private final BankTransactionRepository txns;
    private final BeneficiaryRepository beneficiaries;
    private final DeviceService devices;
    private final MlClient mlClient;
    private final SecurePayProperties props;
    private final com.securepay.repository.PayeeReportRepository payeeReports;

    public RiskEngine(FraudRuleService ruleService, BankTransactionRepository txns, BeneficiaryRepository beneficiaries,
                      DeviceService devices, MlClient mlClient, SecurePayProperties props,
                      com.securepay.repository.PayeeReportRepository payeeReports) {
        this.ruleService = ruleService;
        this.txns = txns;
        this.beneficiaries = beneficiaries;
        this.devices = devices;
        this.mlClient = mlClient;
        this.props = props;
        this.payeeReports = payeeReports;
    }

    public RiskResult assess(RiskContext ctx) {
        Rules rules = ruleService.current();
        List<RiskSignal> signals = new ArrayList<>();
        Long userId = ctx.user().getId();
        BigDecimal amount = ctx.amount();

        // ---- Behaviour: compare with the customer's own recent spending ----
        List<Long> history = txns.recentAmountsPaise(userId, Status.COMPLETED, OUTGOING, PageRequest.of(0, HISTORY_SIZE));
        BigDecimal average = history.isEmpty() ? BigDecimal.ZERO
                : Money.toRupees(history.stream().mapToLong(Long::longValue).sum())
                .divide(BigDecimal.valueOf(history.size()), 2, RoundingMode.HALF_UP);

        if (history.size() >= MIN_HISTORY) {
            rules.enabled("LARGE_AMOUNT").ifPresent(r -> {
                BigDecimal multiplier = rules.thresholdValue(r, "3");
                if (amount.compareTo(LARGE_AMOUNT_FLOOR) > 0 && average.signum() > 0
                        && amount.compareTo(average.multiply(multiplier)) > 0) {
                    BigDecimal times = amount.divide(average, 1, RoundingMode.HALF_UP);
                    signals.add(signal(r, money(amount) + " is " + times + "x your recent average of " + money(average)));
                }
            });
        } else {
            rules.enabled("LARGE_AMOUNT_NO_HISTORY").ifPresent(r -> {
                BigDecimal limit = rules.thresholdValue(r, "50000");
                if (amount.compareTo(limit) >= 0) {
                    signals.add(signal(r, "No spending history yet and the amount is at least " + money(limit)));
                }
            });
        }

        // ---- Velocity: sliding 10-minute window ----
        long recentCount = txns.countSince(userId, ctx.now().minus(Duration.ofMinutes(10)), OUTGOING, LIVE_OR_DECLINED);
        rules.enabled("HIGH_VELOCITY").ifPresent(r -> {
            long limit = rules.thresholdValue(r, "3").longValue();
            if (recentCount + 1 >= limit) {
                signals.add(signal(r, (recentCount + 1) + " outgoing transactions within 10 minutes"));
            }
        });

        // ---- Recipient history ----
        boolean newRecipient = false;
        // Verified merchants and billers are not "new people", so only person-to-person transfers are checked.
        if (ctx.type() == Type.TRANSFER && ctx.to() != null && !ctx.to().isMerchant()) {
            newRecipient = txns.countCompletedTransfersTo(userId, ctx.to().getId()) == 0;
            if (newRecipient) {
                String detail = beneficiaries.findByUserIdAndAccountNumber(userId, ctx.to().getAccountNumber())
                        .map(b -> {
                            long hours = Duration.between(b.getCreatedAt(), ctx.now()).toHours();
                            return "first payment to " + b.getNickname()
                                    + (hours < 24 ? ", added as a beneficiary " + hours + "h ago" : "");
                        })
                        .orElse("first payment to an account that is not in your saved beneficiaries");
                rules.enabled("NEW_BENEFICIARY").ifPresent(r -> signals.add(signal(r, detail)));
            }
        }

        // ---- Device ----
        boolean trustedDevice = devices.isTrusted(userId, ctx.deviceId());
        if (!trustedDevice) {
            rules.enabled("NEW_DEVICE").ifPresent(r ->
                    signals.add(signal(r, "this device has not been verified for your account")));
        }

        // ---- Time of day (bank's local time zone) ----
        int hour = LocalTime.ofInstant(ctx.now(), props.zone()).getHour();
        if (hour < 5) {
            rules.enabled("ODD_HOUR").ifPresent(r -> signals.add(signal(r, "initiated at " + hour + ":00, outside normal hours")));
        }

        // ---- Recent failures ----
        long failures = txns.countSince(userId, ctx.now().minus(Duration.ofHours(1)), EnumSet.allOf(Type.class), FAILED);
        rules.enabled("RECENT_FAILURES").ifPresent(r -> {
            if (failures >= rules.thresholdValue(r, "2").longValue()) {
                signals.add(signal(r, failures + " failed or declined transactions in the last hour"));
            }
        });

        // ---- Possible account takeover ----
        rules.enabled("RECENT_PASSWORD_CHANGE").ifPresent(r -> {
            var changed = ctx.user().getPasswordChangedAt();
            long hours = rules.thresholdValue(r, "24").longValue();
            if (changed != null && changed.isAfter(ctx.now().minus(Duration.ofHours(hours)))) {
                signals.add(signal(r, "password was changed within the last " + hours + " hours"));
            }
        });

        // ---- Balance drain ----
        BigDecimal available = ctx.from().getAvailableBalance();
        BigDecimal balanceRatio = available.signum() > 0
                ? amount.divide(available, 4, RoundingMode.HALF_UP) : BigDecimal.ONE;
        rules.enabled("BALANCE_DRAIN").ifPresent(r -> {
            BigDecimal ratio = rules.thresholdValue(r, "0.9");
            if (balanceRatio.compareTo(ratio) >= 0) {
                signals.add(signal(r, "uses " + balanceRatio.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.HALF_UP)
                        + "% of the available balance"));
            }
        });

        // ---- Possible duplicate ----
        if (ctx.to() != null) {
            rules.enabled("POSSIBLE_DUPLICATE").ifPresent(r -> {
                long minutes = rules.thresholdValue(r, "2").longValue();
                long similar = txns.countSimilarSince(userId, ctx.to().getId(), Money.toPaise(amount),
                        ctx.now().minus(Duration.ofMinutes(minutes)), LIVE);
                if (similar > 0) {
                    signals.add(signal(r, "same amount to the same account within " + minutes + " minutes"));
                }
            });
        }

        // ---- Suspicious fund movement: money flowing back towards the sender (graph check, 1 or 2 hops) ----
        if (ctx.type() == Type.TRANSFER && ctx.to() != null && ctx.senderAccountIds() != null
                && !ctx.senderAccountIds().isEmpty()) {
            rules.enabled("CIRCULAR_FLOW").ifPresent(r -> {
                var since = ctx.now().minus(Duration.ofHours(24));
                long direct = txns.countDirectReturnFlow(ctx.to().getId(), ctx.senderAccountIds(), since);
                long twoHop = direct > 0 ? 0 : txns.countTwoHopReturnFlow(ctx.to().getId(), ctx.senderAccountIds(), since);
                if (direct > 0) {
                    signals.add(signal(r, "this account sent money to you in the last 24 hours (round-tripping)"));
                } else if (twoHop > 0) {
                    signals.add(signal(r, "money from this account reached you through another account in the last 24 hours"));
                }
            });
        }

        // ---- Crowd signal: other customers reported this payee as a scammer ----
        if (ctx.to() != null && ctx.to().getUser() != null && !ctx.to().isOwnedBy(userId)) {
            Long payeeId = ctx.to().getUser().getId();
            rules.enabled("REPORTED_PAYEE").ifPresent(r -> {
                long reports = payeeReports.countByReportedUserId(payeeId);
                if (reports >= rules.thresholdValue(r, "1").longValue()) {
                    signals.add(signal(r, "this payee was reported as a scammer by " + reports + " customer(s)"));
                }
            });
            // ---- Collect-request scam: paying a request from someone you have never paid ----
            if (ctx.collectRequest()) {
                rules.enabled("COLLECT_REQUEST_NEW").ifPresent(r -> {
                    if (txns.countCompletedPaymentsToUser(userId, payeeId) == 0) {
                        signals.add(signal(r, "you are paying a money request from someone you have never paid before"));
                    }
                });
            }
        }

        // ---- Card: brand-new card used for an online payment ----
        if (ctx.card() != null) {
            rules.enabled("CARD_NOT_PRESENT_NEW").ifPresent(r -> {
                long hours = rules.thresholdValue(r, "24").longValue();
                if (ctx.card().getCreatedAt().isAfter(ctx.now().minus(Duration.ofHours(hours)))) {
                    signals.add(signal(r, "card ending " + ctx.card().getLast4() + " was created less than " + hours + " hours ago"));
                }
            });
        }

        int ruleScore = Math.min(100, signals.stream().mapToInt(RiskSignal::points).sum());

        // ---- Layer 3: machine learning ----
        Map<String, Object> features = new LinkedHashMap<>();
        features.put("amount", amount.doubleValue());
        features.put("avg_amount", average.doubleValue());
        features.put("amount_to_avg_ratio", average.signum() > 0
                ? amount.divide(average, 4, RoundingMode.HALF_UP).doubleValue() : 0.0);
        features.put("history_count", history.size());
        features.put("txn_count_10min", recentCount);
        features.put("failed_last_hour", failures);
        features.put("account_age_days", Duration.between(ctx.from().getCreatedAt(), ctx.now()).toDays());
        features.put("new_device", trustedDevice ? 0 : 1);
        features.put("new_beneficiary", newRecipient ? 1 : 0);
        features.put("hour", hour);
        features.put("balance_ratio", balanceRatio.doubleValue());
        // The model was trained on TRANSFER/WITHDRAWAL; payments to merchants look like transfers to it.
        features.put("type", ctx.type() == Type.WITHDRAWAL ? "WITHDRAWAL" : "TRANSFER");
        features.put("category", ctx.category().name());

        Double probability = null;
        String modelVersion = null;
        List<ModelReason> modelReasons = List.of();
        Optional<FraudRule> mlRule = rules.enabled("ML_MODEL");
        if (mlRule.isPresent()) {
            Optional<MlPrediction> prediction = mlClient.predict(features);
            if (prediction.isPresent()) {
                MlPrediction p = prediction.get();
                probability = p.probability();
                modelVersion = p.modelVersion();
                int max = mlRule.get().getPoints();
                int points = (int) Math.round(probability * max);
                // At or above its tuned threshold (<= 1% false positives) the model counts for at least half its weight.
                if (p.flagged()) points = Math.max(points, (max + 1) / 2);
                if (points > 0) {
                    signals.add(new RiskSignal("ML_MODEL", mlRule.get().getName(), points,
                            "model " + modelVersion + " estimates a " + Math.round(probability * 100) + "% fraud probability"
                                    + (p.flagged() ? " and flags this payment" : "")));
                }
                // Only explain predictions that mattered; small SHAP pushes on safe payments are noise.
                if (p.flagged() || probability >= MODEL_REASON_MIN_PROBABILITY) modelReasons = p.reasons();
            }
        }

        int finalScore = Math.min(100, signals.stream().mapToInt(RiskSignal::points).sum());
        RiskLevel level = rules.level(finalScore);
        return new RiskResult(ruleScore, probability, modelVersion, finalScore, level, Rules.decisionFor(level),
                List.copyOf(signals), modelReasons, features);
    }

    private static RiskSignal signal(FraudRule rule, String detail) {
        return new RiskSignal(rule.getCode(), rule.getName(), rule.getPoints(), detail);
    }

    static String money(BigDecimal amount) {
        NumberFormat f = NumberFormat.getNumberInstance(Locale.of("en", "IN"));
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return "₹" + f.format(amount);
    }

    /** Used by callers that want to know if a transaction type is outgoing. */
    public static boolean isOutgoing(BankTransaction.Type type) {
        return OUTGOING.contains(type);
    }
}
