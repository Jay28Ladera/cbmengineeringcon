package com.asmsi.admin_system.pos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The first version of the POS sold the Materials of the Inventory module. Copies the ones it used into the stores' own
 * item list, with the same ids so old sales and stock still match. Does nothing on a database without that version.
 */
@Component @Order(50)
public class PosUpgrade implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(PosUpgrade.class);
    private final JdbcTemplate jdbc;
    public PosUpgrade(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private boolean has(String what, Object... args) { Integer n = jdbc.queryForObject("select count(*) from information_schema." + what, Integer.class, args); return n != null && n > 0; }

    @Override @Transactional
    public void run(ApplicationArguments args) {
        // Columns of the first version that are no longer filled in
        for (String c : new String[]{"cash_bank_id", "other_bank_id"})
            if (has("columns where table_name = 'pos_store' and column_name = ? and is_nullable = 'NO'", c)) jdbc.execute("alter table pos_store alter column " + c + " drop not null");
        if (!has("tables where table_name = 'pos_product'") || jdbc.queryForObject("select count(*) from pos_item", Long.class) > 0) return;
        int n = jdbc.update("insert into pos_item (id, code, name, unit, category, barcode, price, contractor_price, last_cost, vat_exempt, allow_decimal, active)"
                + " select m.id, m.code, m.name, m.unit, c.name, p.barcode, coalesce(p.price, 0), p.contractor_price, case when m.avg_cost > 0 then m.avg_cost else coalesce(m.last_cost, 0) end,"
                + " coalesce(p.vat_exempt, false), coalesce(p.allow_decimal, false), coalesce(p.active, true) and m.active"
                + " from inv_material m left join pos_product p on p.material_id = m.id left join inv_category c on c.id = m.category_id"
                + " where m.id in (select material_id from pos_product union select material_id from pos_stock union select material_id from pos_sale_line)");
        if (n == 0) return;
        jdbc.execute("alter table pos_item alter column id restart with " + (jdbc.queryForObject("select max(id) from pos_item", Long.class) + 1));
        jdbc.update("update pos_stock_move set kind = 'OPENING' where kind = 'ADJUST' and note like 'Opening balance%'");
        log.info("Store POS: {} items copied into the stores' own list", n);
    }
}
