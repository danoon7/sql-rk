package com.qaztel.controller;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.*;

@RestController
@RequestMapping("/api")
@CrossOrigin(origins = "*")
public class TelecomController {

    private final JdbcTemplate jdbc;

    public TelecomController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @ExceptionHandler(Exception.class)
    public Map<String, Object> handleException(Exception e) {
        String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
        return Map.of("success", false, "message", "Ошибка БД/Сервера: " + msg);
    }

    @GetMapping("/public/info")
    public Map<String, Object> getPublicInfo() {
        Map<String, Object> res = new HashMap<>();
        res.put("tariffs", jdbc.queryForList("SELECT * FROM tariffs ORDER BY monthly_fee ASC"));
        res.put("packages", jdbc.queryForList("SELECT * FROM service_packages ORDER BY price ASC"));
        res.put("branches", jdbc.queryForList("SELECT * FROM branches ORDER BY branch_id ASC"));
        return res;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, String> body) {
        String email = body.get("email");
        String password = body.get("password");
        List<Map<String, Object>> users = jdbc.queryForList(
                "SELECT subscriber_id, full_name, iin, email, role, balance FROM subscribers WHERE email = ? AND password_hash = ?",
                email, password
        );
        if (users.isEmpty()) {
            return Map.of("success", false, "message", "Неверный email или пароль");
        }
        Map<String, Object> res = new HashMap<>(users.get(0));
        res.put("success", true);
        return res;
    }

    @PostMapping("/register")
    @Transactional
    public Map<String, Object> register(@RequestBody Map<String, Object> body) {
        String fullName = body.get("fullName").toString().trim();
        String iin = body.get("iin").toString().trim();
        String email = body.get("email").toString().trim();
        String password = body.get("password").toString().trim();
        String phone = body.getOrDefault("phoneNumber", "+7 707 " + (1000000 + new Random().nextInt(8999999))).toString().trim();
        int tariffId = body.get("tariffId") != null ? ((Number) body.get("tariffId")).intValue() : 1;

        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM subscribers WHERE email = ? OR iin = ?", Integer.class, email, iin);
        if (exists != null && exists > 0) {
            return Map.of("success", false, "message", "Пользователь с таким Email или ИИН уже существует");
        }

        String iccid = "89701" + (10000000000000L + new Random().nextInt(900000000));
        Integer subId = jdbc.queryForObject(
                "INSERT INTO subscribers (full_name, iin, email, password_hash, balance, role) VALUES (?, ?, ?, ?, 5000.00, 'USER') RETURNING subscriber_id",
                Integer.class, fullName, iin, email, password);

        jdbc.update("INSERT INTO sim_cards (subscriber_id, phone_number, iccid, status) VALUES (?, ?, ?, 'ACTIVE')",
                subId, phone, iccid);

        Map<String, Object> tariff = jdbc.queryForMap("SELECT * FROM tariffs WHERE tariff_id = ?", tariffId);
        jdbc.update("INSERT INTO subscriptions (subscriber_id, tariff_id, remaining_gb, remaining_minutes, remaining_sms) VALUES (?, ?, ?, ?, ?)",
                subId, tariffId, tariff.get("internet_gb"), tariff.get("voice_minutes"), tariff.get("sms_count"));

        Map<String, Object> res = new HashMap<>();
        res.put("success", true);
        res.put("subscriber_id", subId);
        res.put("full_name", fullName);
        res.put("iin", iin);
        res.put("email", email);
        res.put("role", "USER");
        res.put("message", "Регистрация успешна! Ваш номер: " + phone);
        return res;
    }

    @GetMapping("/tariffs")
    public List<Map<String, Object>> getTariffs() {
        return jdbc.queryForList("SELECT * FROM tariffs ORDER BY monthly_fee ASC");
    }

    @GetMapping("/packages")
    public List<Map<String, Object>> getPackages() {
        return jdbc.queryForList("SELECT * FROM service_packages ORDER BY price ASC");
    }

    @GetMapping("/subscriber/{id}")
    public Map<String, Object> getSubscriberProfile(@PathVariable int id) {
        Map<String, Object> result = new HashMap<>();
        result.put("user", jdbc.queryForMap(
                "SELECT s.subscriber_id, s.full_name, s.iin, s.email, s.balance, s.role, s.created_at, sc.phone_number, sc.iccid, sc.status AS sim_status " +
                "FROM subscribers s LEFT JOIN sim_cards sc ON s.subscriber_id = sc.subscriber_id WHERE s.subscriber_id = ?", id));

        List<Map<String, Object>> subs = jdbc.queryForList(
                "SELECT sub.*, t.tariff_name, t.monthly_fee, t.internet_gb AS max_gb, t.voice_minutes AS max_minutes, t.sms_count AS max_sms " +
                "FROM subscriptions sub JOIN tariffs t ON sub.tariff_id = t.tariff_id WHERE sub.subscriber_id = ?", id);
        result.put("subscription", subs.isEmpty() ? null : subs.get(0));

        result.put("invoices", jdbc.queryForList("SELECT * FROM invoices WHERE subscriber_id = ? ORDER BY created_at DESC", id));
        result.put("payments", jdbc.queryForList("SELECT * FROM payments WHERE subscriber_id = ? ORDER BY payment_date DESC", id));
        result.put("calls", jdbc.queryForList("SELECT * FROM calls WHERE subscriber_id = ? ORDER BY call_time DESC LIMIT 10", id));
        result.put("sms", jdbc.queryForList("SELECT * FROM sms_usage WHERE subscriber_id = ? ORDER BY sent_at DESC LIMIT 10", id));
        result.put("internet", jdbc.queryForList("SELECT * FROM internet_usage WHERE subscriber_id = ? ORDER BY session_time DESC LIMIT 10", id));
        result.put("complaints", jdbc.queryForList("SELECT * FROM complaints WHERE subscriber_id = ? ORDER BY created_at DESC", id));
        result.put("tariffHistory", jdbc.queryForList(
                "SELECT th.changed_at, t1.tariff_name AS old_tariff, t2.tariff_name AS new_tariff " +
                "FROM tariff_history th " +
                "LEFT JOIN tariffs t1 ON th.old_tariff_id = t1.tariff_id " +
                "JOIN tariffs t2 ON th.new_tariff_id = t2.tariff_id " +
                "WHERE th.subscriber_id = ? ORDER BY th.changed_at DESC", id));
        return result;
    }

    @PostMapping("/profile/update")
    public Map<String, Object> updateProfile(@RequestBody Map<String, Object> body) {
        int id = ((Number) body.get("subscriberId")).intValue();
        String fullName = body.get("fullName").toString().trim();
        String email = body.get("email").toString().trim();
        String password = body.get("password") != null ? body.get("password").toString().trim() : "";

        if (!password.isEmpty()) {
            jdbc.update("UPDATE subscribers SET full_name = ?, email = ?, password_hash = ? WHERE subscriber_id = ?",
                    fullName, email, password, id);
        } else {
            jdbc.update("UPDATE subscribers SET full_name = ?, email = ? WHERE subscriber_id = ?",
                    fullName, email, id);
        }
        return Map.of("success", true, "message", "Профиль успешно обновлен", "full_name", fullName, "email", email);
    }

    @PostMapping("/balance/topup")
    @Transactional
    public Map<String, Object> topupBalance(@RequestBody Map<String, Object> body) {
        int id = ((Number) body.get("subscriberId")).intValue();
        BigDecimal amount = new BigDecimal(body.get("amount").toString());
        String method = body.getOrDefault("method", "Kaspi QR").toString();

        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return Map.of("success", false, "message", "Сумма должна быть больше 0");
        }
        jdbc.update("UPDATE subscribers SET balance = balance + ? WHERE subscriber_id = ?", amount, id);
        jdbc.update("INSERT INTO payments (subscriber_id, amount, payment_method) VALUES (?, ?, ?)", id, amount, method);
        return Map.of("success", true, "message", "Баланс пополнен на " + amount + " ₸ (" + method + ")");
    }

    @PostMapping("/sim/toggle")
    public Map<String, Object> toggleSim(@RequestBody Map<String, Object> body) {
        int id = ((Number) body.get("subscriberId")).intValue();
        List<String> list = jdbc.queryForList("SELECT status FROM sim_cards WHERE subscriber_id = ?", String.class, id);
        if (list.isEmpty()) {
            return Map.of("success", false, "message", "У абонента нет SIM-карты");
        }
        String nextStatus = "ACTIVE".equals(list.get(0)) ? "BLOCKED" : "ACTIVE";
        jdbc.update("UPDATE sim_cards SET status = ? WHERE subscriber_id = ?", nextStatus, id);
        return Map.of("success", true, "status", nextStatus, "message",
                "ACTIVE".equals(nextStatus) ? "SIM-карта разблокирована" : "SIM-карта временно заблокирована");
    }

    @PostMapping("/tariff/change")
    @Transactional
    public Map<String, Object> changeTariff(@RequestBody Map<String, Object> body) {
        int subscriberId = ((Number) body.get("subscriberId")).intValue();
        int newTariffId = ((Number) body.get("tariffId")).intValue();

        Integer oldTariffId = jdbc.queryForObject(
                "SELECT tariff_id FROM subscriptions WHERE subscriber_id = ?", Integer.class, subscriberId);
        Map<String, Object> newTariff = jdbc.queryForMap(
                "SELECT * FROM tariffs WHERE tariff_id = ?", newTariffId);

        jdbc.update("INSERT INTO tariff_history (subscriber_id, old_tariff_id, new_tariff_id) VALUES (?, ?, ?)",
                subscriberId, oldTariffId, newTariffId);

        jdbc.update("UPDATE subscriptions SET tariff_id = ?, remaining_gb = ?, remaining_minutes = ?, remaining_sms = ?, " +
                    "start_date = CURRENT_DATE, next_billing_date = CURRENT_DATE + INTERVAL '30 days' WHERE subscriber_id = ?",
                newTariffId, newTariff.get("internet_gb"), newTariff.get("voice_minutes"), newTariff.get("sms_count"), subscriberId);

        return Map.of("success", true, "message", "Тариф изменен на " + newTariff.get("tariff_name"));
    }

    @PostMapping("/package/buy")
    @Transactional
    public Map<String, Object> buyPackage(@RequestBody Map<String, Object> body) {
        int subscriberId = ((Number) body.get("subscriberId")).intValue();
        int packageId = ((Number) body.get("packageId")).intValue();

        Map<String, Object> pkg = jdbc.queryForMap("SELECT * FROM service_packages WHERE package_id = ?", packageId);
        BigDecimal price = (BigDecimal) pkg.get("price");
        BigDecimal balance = jdbc.queryForObject("SELECT balance FROM subscribers WHERE subscriber_id = ?", BigDecimal.class, subscriberId);

        if (balance.compareTo(price) < 0) {
            return Map.of("success", false, "message", "Недостаточно средств на балансе");
        }

        jdbc.update("UPDATE subscribers SET balance = balance - ? WHERE subscriber_id = ?", price, subscriberId);
        jdbc.update("INSERT INTO subscriber_packages (subscriber_id, package_id) VALUES (?, ?)", subscriberId, packageId);
        jdbc.update("UPDATE subscriptions SET remaining_gb = remaining_gb + ?, remaining_minutes = remaining_minutes + ?, remaining_sms = remaining_sms + ? WHERE subscriber_id = ?",
                pkg.get("extra_gb"), pkg.get("extra_minutes"), pkg.get("extra_sms"), subscriberId);

        return Map.of("success", true, "message", "Пакет подключен: " + pkg.get("package_name"));
    }

    @PostMapping("/usage/internet")
    @Transactional
    public Map<String, Object> useInternet(@RequestBody Map<String, Object> body) {
        int subscriberId = ((Number) body.get("subscriberId")).intValue();
        BigDecimal usedGb = new BigDecimal(body.get("usedGb").toString());

        int updated = jdbc.update(
                "UPDATE subscriptions SET remaining_gb = remaining_gb - ? WHERE subscriber_id = ? AND remaining_gb >= ?",
                usedGb, subscriberId, usedGb);
        if (updated == 0) {
            return Map.of("success", false, "message", "Недостаточно гигабайт на тарифе");
        }
        jdbc.update("INSERT INTO internet_usage (subscriber_id, used_gb) VALUES (?, ?)", subscriberId, usedGb);
        return Map.of("success", true, "message", "Списано " + usedGb + " ГБ");
    }

    @PostMapping("/usage/call")
    @Transactional
    public Map<String, Object> makeCall(@RequestBody Map<String, Object> body) {
        int subscriberId = ((Number) body.get("subscriberId")).intValue();
        String receiver = body.get("receiverNumber").toString();
        int minutes = ((Number) body.get("minutes")).intValue();

        int updated = jdbc.update(
                "UPDATE subscriptions SET remaining_minutes = remaining_minutes - ? WHERE subscriber_id = ? AND remaining_minutes >= ?",
                minutes, subscriberId, minutes);
        if (updated == 0) {
            return Map.of("success", false, "message", "Недостаточно минут на тарифе");
        }
        jdbc.update("INSERT INTO calls (subscriber_id, receiver_number, duration_minutes) VALUES (?, ?, ?)",
                subscriberId, receiver, minutes);
        return Map.of("success", true, "message", "Звонок зафиксирован (" + minutes + " мин)");
    }

    @PostMapping("/usage/sms")
    @Transactional
    public Map<String, Object> sendSms(@RequestBody Map<String, Object> body) {
        int subscriberId = ((Number) body.get("subscriberId")).intValue();
        String receiver = body.get("receiverNumber").toString();

        int updated = jdbc.update(
                "UPDATE subscriptions SET remaining_sms = remaining_sms - 1 WHERE subscriber_id = ? AND remaining_sms >= 1",
                subscriberId);
        if (updated == 0) {
            return Map.of("success", false, "message", "Недостаточно SMS на тарифе");
        }
        jdbc.update("INSERT INTO sms_usage (subscriber_id, receiver_number) VALUES (?, ?)", subscriberId, receiver);
        return Map.of("success", true, "message", "SMS отправлено на " + receiver);
    }

    @PostMapping("/invoice/pay")
    @Transactional
    public Map<String, Object> payInvoice(@RequestBody Map<String, Object> body) {
        int invoiceId = ((Number) body.get("invoiceId")).intValue();
        String method = body.getOrDefault("method", "Kaspi QR").toString();

        Map<String, Object> inv = jdbc.queryForMap("SELECT * FROM invoices WHERE invoice_id = ?", invoiceId);
        if ("PAID".equals(inv.get("status"))) {
            return Map.of("success", false, "message", "Счет уже оплачен");
        }
        int subscriberId = ((Number) inv.get("subscriber_id")).intValue();
        BigDecimal amount = (BigDecimal) inv.get("amount");

        jdbc.update("UPDATE invoices SET status = 'PAID' WHERE invoice_id = ?", invoiceId);
        jdbc.update("INSERT INTO payments (subscriber_id, invoice_id, amount, payment_method) VALUES (?, ?, ?, ?)",
                subscriberId, invoiceId, amount, method);
        return Map.of("success", true, "message", "Счет #" + invoiceId + " оплачен");
    }

    @PostMapping("/complaints")
    public Map<String, Object> createComplaint(@RequestBody Map<String, Object> body) {
        jdbc.update("INSERT INTO complaints (subscriber_id, employee_id, subject, description) VALUES (?, 2, ?, ?)",
                ((Number) body.get("subscriberId")).intValue(),
                body.get("subject").toString(),
                body.get("description").toString());
        return Map.of("success", true, "message", "Обращение отправлено! Горячая линия: +7 707 497 3511");
    }

    @PostMapping("/admin/sim/register")
    @Transactional
    public Map<String, Object> registerSim(@RequestBody Map<String, Object> body) {
        String fullName = body.get("fullName").toString();
        String iin = body.get("iin").toString();
        String email = body.get("email").toString();
        String phone = body.get("phoneNumber").toString();
        int tariffId = ((Number) body.get("tariffId")).intValue();
        String iccid = "89701" + (10000000000000L + new Random().nextInt(900000000));

        Integer subId = jdbc.queryForObject(
                "INSERT INTO subscribers (full_name, iin, email, password_hash, balance, role) VALUES (?, ?, ?, '123456', 5000.00, 'USER') RETURNING subscriber_id",
                Integer.class, fullName, iin, email);

        jdbc.update("INSERT INTO sim_cards (subscriber_id, phone_number, iccid, status) VALUES (?, ?, ?, 'ACTIVE')",
                subId, phone, iccid);

        Map<String, Object> tariff = jdbc.queryForMap("SELECT * FROM tariffs WHERE tariff_id = ?", tariffId);
        jdbc.update("INSERT INTO subscriptions (subscriber_id, tariff_id, remaining_gb, remaining_minutes, remaining_sms) VALUES (?, ?, ?, ?, ?)",
                subId, tariffId, tariff.get("internet_gb"), tariff.get("voice_minutes"), tariff.get("sms_count"));

        return Map.of("success", true, "message", "SIM-карта " + phone + " успешно зарегистрирована");
    }

    @PostMapping("/admin/billing/run")
    @Transactional
    public Map<String, Object> runMonthlyBilling() {
        String period = YearMonth.now().toString();
        int count = jdbc.update(
                "INSERT INTO invoices (subscriber_id, amount, billing_period, status) " +
                "SELECT s.subscriber_id, t.monthly_fee, ?, 'UNPAID' " +
                "FROM subscriptions s JOIN tariffs t ON s.tariff_id = t.tariff_id", period);
        return Map.of("success", true, "message", "Сформировано счетов за " + period + ": " + count);
    }

    @PostMapping("/admin/complaint/status")
    public Map<String, Object> updateComplaintStatus(@RequestBody Map<String, Object> body) {
        int complaintId = ((Number) body.get("complaintId")).intValue();
        String status = body.get("status").toString();
        jdbc.update("UPDATE complaints SET status = ? WHERE complaint_id = ?", status, complaintId);
        return Map.of("success", true, "message", "Статус обращения #" + complaintId + " изменен на " + status);
    }

    @PostMapping("/admin/employee/add")
    public Map<String, Object> addEmployee(@RequestBody Map<String, Object> body) {
        jdbc.update("INSERT INTO employees (branch_id, full_name, position, email) VALUES (?, ?, ?, ?)",
                ((Number) body.get("branchId")).intValue(),
                body.get("fullName").toString(),
                body.get("position").toString(),
                body.get("email").toString());
        return Map.of("success", true, "message", "Сотрудник успешно добавлен");
    }

    @GetMapping("/admin/analytics")
    public Map<String, Object> getAnalytics() {
        Map<String, Object> res = new HashMap<>();

        BigDecimal arpu = jdbc.queryForObject(
                "SELECT COALESCE(ROUND(SUM(p.amount) / NULLIF((SELECT COUNT(*) FROM subscribers WHERE role = 'USER'), 0), 2), 0) FROM payments p",
                BigDecimal.class);
        BigDecimal totalRevenue = jdbc.queryForObject("SELECT COALESCE(SUM(amount), 0) FROM payments", BigDecimal.class);
        Integer totalSubscribers = jdbc.queryForObject("SELECT COUNT(*) FROM subscribers WHERE role = 'USER'", Integer.class);
        Integer activeSims = jdbc.queryForObject("SELECT COUNT(*) FROM sim_cards WHERE status = 'ACTIVE'", Integer.class);

        res.put("arpu", arpu);
        res.put("totalRevenue", totalRevenue);
        res.put("totalSubscribers", totalSubscribers);
        res.put("activeSims", activeSims);

        res.put("popularTariffs", jdbc.queryForList(
                "SELECT t.tariff_name, COUNT(s.subscription_id) AS users_count " +
                "FROM tariffs t LEFT JOIN subscriptions s ON t.tariff_id = s.tariff_id " +
                "GROUP BY t.tariff_id, t.tariff_name ORDER BY users_count DESC"));

        res.put("revenueByTariff", jdbc.queryForList(
                "SELECT t.tariff_name, COALESCE(SUM(p.amount), COUNT(sub.subscription_id) * t.monthly_fee) AS tariff_revenue " +
                "FROM tariffs t " +
                "LEFT JOIN subscriptions sub ON t.tariff_id = sub.tariff_id " +
                "LEFT JOIN payments p ON sub.subscriber_id = p.subscriber_id " +
                "GROUP BY t.tariff_id, t.tariff_name, t.monthly_fee ORDER BY tariff_revenue DESC"));

        res.put("vipClients", jdbc.queryForList(
                "SELECT s.subscriber_id, s.full_name, sc.phone_number, t.tariff_name, s.balance, " +
                "COALESCE(SUM(p.amount), 0) AS total_paid, " +
                "(s.balance + COALESCE(SUM(p.amount), 0)) AS vip_score " +
                "FROM subscribers s " +
                "LEFT JOIN sim_cards sc ON s.subscriber_id = sc.subscriber_id " +
                "LEFT JOIN subscriptions sub ON s.subscriber_id = sub.subscriber_id " +
                "LEFT JOIN tariffs t ON sub.tariff_id = t.tariff_id " +
                "LEFT JOIN payments p ON s.subscriber_id = p.subscriber_id " +
                "WHERE s.role = 'USER' " +
                "GROUP BY s.subscriber_id, s.full_name, sc.phone_number, t.tariff_name, s.balance " +
                "ORDER BY vip_score DESC LIMIT 6"));

        res.put("topInternetUsers", jdbc.queryForList(
                "SELECT s.full_name, sc.phone_number, COALESCE(SUM(iu.used_gb), 0) AS total_gb " +
                "FROM subscribers s " +
                "JOIN sim_cards sc ON s.subscriber_id = sc.subscriber_id " +
                "LEFT JOIN internet_usage iu ON s.subscriber_id = iu.subscriber_id " +
                "WHERE s.role = 'USER' GROUP BY s.subscriber_id, s.full_name, sc.phone_number " +
                "ORDER BY total_gb DESC LIMIT 6"));

        res.put("revenueByMethod", jdbc.queryForList(
                "SELECT payment_method, SUM(amount) AS total FROM payments GROUP BY payment_method"));

        res.put("subscribers", jdbc.queryForList(
                "SELECT s.subscriber_id, s.full_name, s.iin, s.email, sc.phone_number, sc.iccid, " +
                "t.tariff_name, t.monthly_fee, sub.remaining_gb, sub.remaining_minutes, s.balance, sc.status " +
                "FROM subscribers s " +
                "LEFT JOIN sim_cards sc ON s.subscriber_id = sc.subscriber_id " +
                "LEFT JOIN subscriptions sub ON s.subscriber_id = sub.subscriber_id " +
                "LEFT JOIN tariffs t ON sub.tariff_id = t.tariff_id " +
                "WHERE s.role = 'USER' ORDER BY s.subscriber_id DESC"));

        res.put("complaints", jdbc.queryForList(
                "SELECT c.complaint_id, s.full_name, c.subject, c.description, c.status, c.created_at " +
                "FROM complaints c JOIN subscribers s ON c.subscriber_id = s.subscriber_id ORDER BY c.created_at DESC"));

        res.put("branches", jdbc.queryForList("SELECT * FROM branches ORDER BY branch_id"));
        res.put("employees", jdbc.queryForList(
                "SELECT e.*, b.branch_name FROM employees e LEFT JOIN branches b ON e.branch_id = b.branch_id ORDER BY e.employee_id"));
        return res;
    }
}
