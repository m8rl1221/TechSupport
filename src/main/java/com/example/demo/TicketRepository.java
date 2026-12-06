package com.example.demo;

import com.example.demo.Models.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.*;

interface ITicketRepo {
    Optional<User> findUserByUsername(String username);
    Optional<String> findEmployeeEmail(int empId);
    int insertTicket(String title, String desc, int catId, int priId, int cusId);
    Optional<TicketDetail> findTicketById(int ticketId);
    List<TicketDetail> findTickets(Integer staId, Integer priId, Integer empId, Integer cusId,
                                   String search, String sortBy, String sortDir);
    void assignEmployee(int ticketId, int empId);
    void updateStatus(int ticketId, int newStaId, String solution);
    void insertHistory(int ticketId, Integer prevStaId, int newStaId, Integer cusId, Integer empId, String detail);
    void insertComment(int ticketId, Integer cusId, Integer empId, String text, boolean internal);
    List<CommentItem> findComments(int ticketId, boolean includeInternal);
    List<HistoryItem> findHistory(int ticketId);
    int insertNotification(int ticketId, String type, String recipient, String subject, String body);
    List<NotificationItem> findPendingNotifications();
    List<NotificationItem> findRecentNotifications();
    void markNotificationSent(int notId);
    void markNotificationError(int notId);
    List<CategoryItem> findCategories();
    List<PriorityItem> findPriorities();
    List<StatusItem> findStatuses();
    List<WorkloadItem> findWorkload();
}

@Repository
public class TicketRepository implements ITicketRepo {

    private static final Map<String, String> SORT_MAP = Map.of(
            "id", "tic_id",
            "priority", "pri_id",
            "status", "sta_id",
            "createdAt", "tic_created_at",
            "hoursElapsed", "hours_elapsed"
    );

    private final JdbcTemplate jdbc;

    public TicketRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static LocalDateTime toLdt(Timestamp ts) {
        return ts != null ? ts.toLocalDateTime() : null;
    }

    private final RowMapper<TicketDetail> ticketMapper = (rs, n) -> new TicketDetail(
            rs.getInt("tic_id"), rs.getString("tic_title"), rs.getString("tic_description"),
            rs.getString("category"), rs.getInt("pri_id"), rs.getString("priority"),
            rs.getInt("sta_id"), rs.getString("status"), rs.getInt("cus_id"),
            rs.getString("customer"), rs.getString("customer_email"),
            rs.getObject("emp_id", Integer.class), rs.getString("technician"),
            toLdt(rs.getTimestamp("tic_created_at")), toLdt(rs.getTimestamp("tic_assigned_at")),
            toLdt(rs.getTimestamp("tic_resolved_at")), toLdt(rs.getTimestamp("tic_closed_at")),
            rs.getString("tic_solution"), rs.getObject("hours_elapsed", Integer.class)
    );

    private final RowMapper<NotificationItem> notifMapper = (rs, n) -> new NotificationItem(
            rs.getInt("not_id"), rs.getInt("tic_id"), rs.getString("not_type"),
            rs.getString("not_recipient"), rs.getString("not_subject"), rs.getString("not_body"),
            toLdt(rs.getTimestamp("not_date")), rs.getString("not_status"),
            toLdt(rs.getTimestamp("not_sent_at")), rs.getInt("not_attempts")
    );

    @Override
    public Optional<User> findUserByUsername(String username) {
        List<User> emps = jdbc.query("""
                SELECT emp_id, emp_first_name, emp_last_name, emp_email,
                       emp_username, emp_password, emp_role, emp_active
                FROM dbo.EMPLOYEE WHERE emp_username = ? AND emp_active = 1
                """, (rs, n) -> new Employee(
                rs.getInt("emp_id"), rs.getString("emp_first_name"), rs.getString("emp_last_name"),
                rs.getString("emp_email"), rs.getString("emp_username"), rs.getString("emp_password"),
                rs.getBoolean("emp_active"), rs.getString("emp_role")), username);
        if (!emps.isEmpty()) return Optional.of(emps.get(0));

        List<User> custs = jdbc.query("""
                SELECT cus_id, cus_first_name, cus_last_name, cus_email, cus_phone,
                       cus_department, cus_username, cus_password, cus_active
                FROM dbo.CUSTOMER WHERE cus_username = ? AND cus_active = 1
                """, (rs, n) -> new Customer(
                rs.getInt("cus_id"), rs.getString("cus_first_name"), rs.getString("cus_last_name"),
                rs.getString("cus_email"), rs.getString("cus_username"), rs.getString("cus_password"),
                rs.getBoolean("cus_active"), rs.getString("cus_phone"), rs.getString("cus_department")), username);
        return custs.stream().findFirst();
    }

    @Override
    public Optional<String> findEmployeeEmail(int empId) {
        return jdbc.query("SELECT emp_email FROM dbo.EMPLOYEE WHERE emp_id = ? AND emp_active = 1",
                (rs, n) -> rs.getString("emp_email"), empId).stream().findFirst();
    }

    @Override
    public int insertTicket(String title, String desc, int catId, int priId, int cusId) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO dbo.TICKET (tic_title, tic_description, cat_id, pri_id, sta_id, cus_id)
                    VALUES (?, ?, ?, ?, 1, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, title);
            ps.setString(2, desc);
            ps.setInt(3, catId);
            ps.setInt(4, priId);
            ps.setInt(5, cusId);
            return ps;
        }, kh);
        return kh.getKey().intValue();
    }

    @Override
    public Optional<TicketDetail> findTicketById(int ticketId) {
        return jdbc.query("SELECT * FROM dbo.VW_TICKET_DETAIL WHERE tic_id = ?", ticketMapper, ticketId)
                .stream().findFirst();
    }

    @Override
    public List<TicketDetail> findTickets(Integer staId, Integer priId, Integer empId, Integer cusId,
                                          String search, String sortBy, String sortDir) {
        StringBuilder sql = new StringBuilder("SELECT * FROM dbo.VW_TICKET_DETAIL WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (staId != null) { sql.append(" AND sta_id = ?"); params.add(staId); }
        if (priId != null) { sql.append(" AND pri_id = ?"); params.add(priId); }
        if (empId != null) { sql.append(" AND emp_id = ?"); params.add(empId); }
        if (cusId != null) { sql.append(" AND cus_id = ?"); params.add(cusId); }
        if (search != null && !search.isBlank()) {
            sql.append(" AND (tic_title LIKE ? OR customer LIKE ? OR CAST(tic_id AS varchar(10)) = ?)");
            String p = "%" + search.trim() + "%";
            params.add(p); params.add(p); params.add(search.trim());
        }
        String col = SORT_MAP.getOrDefault(sortBy == null ? "" : sortBy, "pri_id");
        String dir = "DESC".equalsIgnoreCase(sortDir) ? "DESC" : "ASC";
        sql.append(" ORDER BY ").append(col).append(" ").append(dir);
        if (!"tic_created_at".equals(col)) {
            sql.append(", tic_created_at DESC");
        }
        return jdbc.query(sql.toString(), ticketMapper, params.toArray());
    }

    @Override
    public void assignEmployee(int ticketId, int empId) {
        jdbc.update("""
                UPDATE dbo.TICKET
                SET emp_id = ?, sta_id = CASE WHEN sta_id = 1 THEN 2 ELSE sta_id END,
                    tic_assigned_at = COALESCE(tic_assigned_at, GETDATE())
                WHERE tic_id = ?
                """, empId, ticketId);
    }

    @Override
    public void updateStatus(int ticketId, int newStaId, String solution) {
        if (newStaId == 5) {
            jdbc.update("UPDATE dbo.TICKET SET sta_id = 5, tic_resolved_at = GETDATE(), tic_solution = ? WHERE tic_id = ?",
                    solution, ticketId);
        } else if (newStaId == 6) {
            jdbc.update("UPDATE dbo.TICKET SET sta_id = 6, tic_closed_at = GETDATE() WHERE tic_id = ?", ticketId);
        } else {
            jdbc.update("UPDATE dbo.TICKET SET sta_id = ? WHERE tic_id = ?", newStaId, ticketId);
        }
    }

    @Override
    public void insertHistory(int ticketId, Integer prevStaId, int newStaId,
                              Integer cusId, Integer empId, String detail) {
        jdbc.update("""
                INSERT INTO dbo.TICKET_HISTORY
                    (tic_id, his_previous_sta_id, his_new_sta_id, cus_id, emp_id, his_detail)
                VALUES (?, ?, ?, ?, ?, ?)
                """, ps -> {
            ps.setInt(1, ticketId);
            ps.setObject(2, prevStaId, Types.INTEGER);
            ps.setInt(3, newStaId);
            ps.setObject(4, cusId, Types.INTEGER);
            ps.setObject(5, empId, Types.INTEGER);
            ps.setString(6, detail);
        });
    }

    @Override
    public void insertComment(int ticketId, Integer cusId, Integer empId, String text, boolean internal) {
        jdbc.update("""
                INSERT INTO dbo.TICKET_COMMENT (tic_id, cus_id, emp_id, com_text, com_internal)
                VALUES (?, ?, ?, ?, ?)
                """, ps -> {
            ps.setInt(1, ticketId);
            ps.setObject(2, cusId, Types.INTEGER);
            ps.setObject(3, empId, Types.INTEGER);
            ps.setString(4, text);
            ps.setBoolean(5, internal);
        });
    }

    @Override
    public List<CommentItem> findComments(int ticketId, boolean includeInternal) {
        String sql = """
                SELECT cm.com_id, cm.tic_id,
                       COALESCE(e.emp_first_name + ' ' + e.emp_last_name,
                                c.cus_first_name + ' ' + c.cus_last_name) AS author_name,
                       CASE WHEN cm.emp_id IS NOT NULL THEN e.emp_role ELSE 'CUSTOMER' END AS author_type,
                       cm.com_date, cm.com_text, cm.com_internal
                FROM dbo.TICKET_COMMENT cm
                LEFT JOIN dbo.EMPLOYEE e ON e.emp_id = cm.emp_id
                LEFT JOIN dbo.CUSTOMER c ON c.cus_id = cm.cus_id
                WHERE cm.tic_id = ?
                """ + (includeInternal ? "" : " AND cm.com_internal = 0") + " ORDER BY cm.com_date ASC";
        return jdbc.query(sql, (rs, n) -> new CommentItem(
                rs.getInt("com_id"), rs.getInt("tic_id"), rs.getString("author_name"),
                rs.getString("author_type"), toLdt(rs.getTimestamp("com_date")),
                rs.getString("com_text"), rs.getBoolean("com_internal")), ticketId);
    }

    @Override
    public List<HistoryItem> findHistory(int ticketId) {
        return jdbc.query("""
                SELECT h.his_id, h.tic_id, h.his_date,
                       sp.sta_name AS prev_status, sn.sta_name AS new_status,
                       COALESCE(e.emp_first_name + ' ' + e.emp_last_name,
                                c.cus_first_name + ' ' + c.cus_last_name, 'SYSTEM') AS author_name,
                       h.his_detail
                FROM dbo.TICKET_HISTORY h
                LEFT JOIN dbo.TICKET_STATUS sp ON sp.sta_id = h.his_previous_sta_id
                INNER JOIN dbo.TICKET_STATUS sn ON sn.sta_id = h.his_new_sta_id
                LEFT JOIN dbo.EMPLOYEE e ON e.emp_id = h.emp_id
                LEFT JOIN dbo.CUSTOMER c ON c.cus_id = h.cus_id
                WHERE h.tic_id = ? ORDER BY h.his_date ASC
                """, (rs, n) -> new HistoryItem(
                rs.getInt("his_id"), rs.getInt("tic_id"), toLdt(rs.getTimestamp("his_date")),
                rs.getString("prev_status"), rs.getString("new_status"),
                rs.getString("author_name"), rs.getString("his_detail")), ticketId);
    }

    @Override
    public int insertNotification(int ticketId, String type, String recipient, String subject, String body) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(conn -> {
            PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO dbo.NOTIFICATION (tic_id, not_type, not_recipient, not_subject, not_body)
                    VALUES (?, ?, ?, ?, ?)
                    """, Statement.RETURN_GENERATED_KEYS);
            ps.setInt(1, ticketId);
            ps.setString(2, type);
            ps.setString(3, recipient);
            ps.setString(4, subject);
            ps.setString(5, body);
            return ps;
        }, kh);
        return kh.getKey().intValue();
    }

    @Override
    public List<NotificationItem> findPendingNotifications() {
        return jdbc.query("SELECT * FROM dbo.NOTIFICATION WHERE not_status IN ('PENDING','ERROR') ORDER BY not_date ASC", notifMapper);
    }

    @Override
    public List<NotificationItem> findRecentNotifications() {
        return jdbc.query("SELECT TOP 50 * FROM dbo.NOTIFICATION ORDER BY not_date DESC", notifMapper);
    }

    @Override
    public void markNotificationSent(int notId) {
        jdbc.update("UPDATE dbo.NOTIFICATION SET not_status = 'SENT', not_sent_at = GETDATE(), not_attempts = not_attempts + 1 WHERE not_id = ?", notId);
    }

    @Override
    public void markNotificationError(int notId) {
        jdbc.update("UPDATE dbo.NOTIFICATION SET not_status = 'ERROR', not_attempts = not_attempts + 1 WHERE not_id = ?", notId);
    }

    @Override
    public List<CategoryItem> findCategories() {
        return jdbc.query("SELECT cat_id, cat_name, cat_description FROM dbo.CATEGORY ORDER BY cat_id",
                (rs, n) -> new CategoryItem(rs.getInt("cat_id"), rs.getString("cat_name"), rs.getString("cat_description")));
    }

    @Override
    public List<PriorityItem> findPriorities() {
        return jdbc.query("SELECT pri_id, pri_name, pri_response_hours FROM dbo.PRIORITY ORDER BY pri_id",
                (rs, n) -> new PriorityItem(rs.getInt("pri_id"), rs.getString("pri_name"), rs.getInt("pri_response_hours")));
    }

    @Override
    public List<StatusItem> findStatuses() {
        return jdbc.query("SELECT sta_id, sta_name FROM dbo.TICKET_STATUS ORDER BY sta_id",
                (rs, n) -> new StatusItem(rs.getInt("sta_id"), rs.getString("sta_name")));
    }

    @Override
    public List<WorkloadItem> findWorkload() {
        return jdbc.query("SELECT emp_id, employee, emp_role, active_tickets FROM dbo.VW_TECHNICIAN_WORKLOAD ORDER BY active_tickets ASC",
                (rs, n) -> new WorkloadItem(rs.getInt("emp_id"), rs.getString("employee"), rs.getString("emp_role"), rs.getInt("active_tickets")));
    }
}