package com.bw.pdfixit.ui.invoicemanager;

import com.bw.pdfixit.I18n;
import com.bw.pdfixit.invoice.Party;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * A list of parties with a check box each, to choose which are copied from one address book into another.
 */
final class PartyPicker extends JPanel {

    private final List<Party> parties;
    private final boolean[] checked;
    private final Model model = new Model();

    private final class Model extends AbstractTableModel {
        @Override
        public int getRowCount() {
            return parties.size();
        }

        @Override
        public int getColumnCount() {
            return 4;
        }

        @Override
        public String getColumnName(int column) {
            return switch (column) {
                case 0 -> "";
                case 1 -> I18n.t("party.name");
                case 2 -> I18n.t("party.city");
                default -> I18n.t("print.label.buyer.customerId");
            };
        }

        @Override
        public Class<?> getColumnClass(int column) {
            return column == 0 ? Boolean.class : String.class;
        }

        @Override
        public boolean isCellEditable(int row, int column) {
            return column == 0;
        }

        @Override
        public Object getValueAt(int row, int column) {
            Party p = parties.get(row);
            return switch (column) {
                case 0 -> checked[row];
                case 1 -> p.displayName();
                case 2 -> p.city;
                default -> p.customerId;
            };
        }

        @Override
        public void setValueAt(Object value, int row, int column) {
            checked[row] = Boolean.TRUE.equals(value);
            fireTableCellUpdated(row, column);
        }
    }

    /**
     * @param parties The parties to choose from, none is checked at first.
     */
    PartyPicker(List<Party> parties) {
        super(new BorderLayout(0, 6));
        this.parties = parties;
        this.checked = new boolean[parties.size()];
        JTable table = new JTable(model);
        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.setAutoCreateRowSorter(true);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(520, 260));
        add(scroll, BorderLayout.CENTER);

        JButton all = new JButton(I18n.t("manager.pick.all"));
        all.addActionListener(e -> setAll(true));
        JButton none = new JButton(I18n.t("manager.pick.none"));
        none.addActionListener(e -> setAll(false));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        buttons.add(all);
        buttons.add(none);
        add(buttons, BorderLayout.SOUTH);
    }

    private void setAll(boolean value) {
        java.util.Arrays.fill(checked, value);
        model.fireTableDataChanged();
    }

    /**
     * The checked parties, in the order of the list.
     */
    List<Party> selected() {
        List<Party> result = new ArrayList<>();
        for (int i = 0; i < parties.size(); ++i)
            if (checked[i])
                result.add(parties.get(i));
        return result;
    }

    /**
     * Asks which parties to copy.
     *
     * @param message The text above the list.
     * @return The chosen parties, empty if the user cancelled or chose none.
     */
    static List<Party> choose(Component parent, String title, String message, List<Party> parties) {
        if (parties.isEmpty()) {
            JOptionPane.showMessageDialog(parent, I18n.t("manager.pick.empty"), title, JOptionPane.INFORMATION_MESSAGE);
            return List.of();
        }
        PartyPicker picker = new PartyPicker(parties);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        JComponent text = new JLabel(message);
        text.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
        panel.add(text, BorderLayout.NORTH);
        panel.add(picker, BorderLayout.CENTER);
        int answer = JOptionPane.showConfirmDialog(parent, panel, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE);
        return answer == JOptionPane.OK_OPTION ? picker.selected() : List.of();
    }
}
