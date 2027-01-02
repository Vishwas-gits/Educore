package com.educore.ui;

import java.awt.*;
import javax.swing.*;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicComboBoxUI;
import javax.swing.plaf.basic.BasicArrowButton;
import javax.swing.plaf.basic.BasicTabbedPaneUI;
import javax.swing.table.DefaultTableCellRenderer;

final class ManagementStyle {
    private final Color canvas, surface, ink, muted, border, accent, soft, green, danger;
    private static final Color BLUE = new Color(0x2557DF);

    ManagementStyle(boolean dark) {
        canvas = new Color(dark ? 0x101425 : 0xF6F7FC);
        surface = new Color(dark ? 0x1B2137 : 0xFFFFFF);
        ink = new Color(dark ? 0xF3F4FF : 0x18203D);
        muted = new Color(dark ? 0xB7C0DD : 0x5B6781);
        border = new Color(dark ? 0x323B55 : 0xE1E5EF);
        accent = new Color(dark ? 0x9CBAFF : 0x2456DB);
        soft = new Color(dark ? 0x22385F : 0xECF3FF);
        green = new Color(dark ? 0x79E3BD : 0x087557);
        danger = new Color(dark ? 0xFFA4B0 : 0xBE3453);
    }

    private static Font font(int size, boolean bold) {
        return new Font(Font.SANS_SERIF, bold ? Font.BOLD : Font.PLAIN, size);
    }

    private static void round(Graphics g, JComponent c, Color fill, Color outline) {
        Graphics2D copy = (Graphics2D) g.create();
        copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        copy.setColor(fill);
        copy.fillRoundRect(0, 0, c.getWidth()-1, c.getHeight()-1, 16, 16);
        copy.setColor(outline);
        copy.drawRoundRect(0, 0, c.getWidth()-1, c.getHeight()-1, 16, 16);
        copy.dispose();
    }

    static final class Card extends JPanel {
        Card(int pad) {
            super(new BorderLayout(0, 6));
            setOpaque(false);
            setBorder(BorderFactory.createEmptyBorder(pad, pad, pad, pad));
        }
        @Override protected void paintComponent(Graphics g) {
            round(g, this, getBackground(), getForeground());
            super.paintComponent(g);
        }
    }

    void apply(Component c) {
        if (c instanceof JTabbedPane tabs) {
            styleTabs(tabs);
            for (int i = 0; i < tabs.getTabCount(); i++) apply(tabs.getComponentAt(i));
        } else if (c instanceof JPanel panel) {
            boolean card = panel instanceof Card;
            panel.setBackground(card ? surface : canvas);
            panel.setForeground(border);
            for (Component child : panel.getComponents()) apply(child);
        } else if (c instanceof JScrollPane scroll) {
            scroll.setBorder(BorderFactory.createLineBorder(border));
            scroll.getViewport().setBackground(surface);
            apply(scroll.getViewport().getView());
        } else if (c instanceof JTable table) {
            styleTable(table);
        } else if (c instanceof JButton button) {
            styleButton(button);
        } else if (c instanceof JLabel label) {
            String style = String.valueOf(label.getClientProperty("style"));
            label.setForeground(switch (style) {
                case "metric" -> accent;
                case "title", "heading" -> ink;
                default -> muted;
            });
            label.setFont(switch (style) {
                case "metric" -> font(25, true);
                case "title" -> font(22, true);
                case "heading" -> font(15, true);
                default -> font(13, false);
            });
        } else if (c instanceof JTextField || c instanceof JComboBox<?>) {
            c.setFont(font(13, false));
            c.setForeground(ink);
            c.setBackground(surface);
            c.setPreferredSize(new Dimension(180, 34));
            if (c instanceof JComboBox<?> combo) {
                combo.setUI(new BasicComboBoxUI() {
                    @Override protected JButton createArrowButton() {
                        return new BasicArrowButton(SwingConstants.SOUTH, soft, border, accent, surface);
                    }
                });
                combo.setBorder(BorderFactory.createLineBorder(border));
            }
            if (c instanceof JTextField field) {
                field.setCaretColor(ink);
                field.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(border),
                    BorderFactory.createEmptyBorder(0, 9, 0, 9)));
            }
        }
    }

    void styleTabs(JTabbedPane tabs) {
        tabs.setBackground(canvas);
        tabs.setForeground(ink);
        tabs.setFont(font(14, true));
        tabs.setUI(new BasicTabbedPaneUI() {
            @Override protected void installDefaults() {
                super.installDefaults();
                tabInsets = new Insets(9, 15, 9, 15);
                selectedTabPadInsets = new Insets(0, 0, 0, 0);
                contentBorderInsets = new Insets(1, 0, 0, 0);
                focus = accent;
            }
            @Override protected void paintTabBackground(Graphics g, int placement, int index,
                    int x, int y, int w, int h, boolean selected) {
                g.setColor(selected ? soft : canvas);
                g.fillRect(x, y, w, h);
            }
            @Override protected void paintTabBorder(Graphics g, int placement, int index,
                    int x, int y, int w, int h, boolean selected) {
                if (selected) {
                    g.setColor(accent);
                    g.fillRect(x, y+h-3, w, 3);
                }
            }
            @Override protected void paintContentBorder(Graphics g, int placement, int selectedIndex) {
                g.setColor(border);
                g.fillRect(0, calculateTabAreaHeight(placement, runCount, maxTabHeight), tabs.getWidth(), 1);
            }
        });
    }

    private void styleButton(JButton button) {
        String title = button.getText() == null ? "" : button.getText();
        boolean isSidebarNav = Boolean.TRUE.equals(button.getClientProperty("sidebarNav"));
        boolean primary = !isSidebarNav && (title.startsWith("Add") || title.equals("Search") || title.startsWith("Enroll"));
        boolean destructive = !isSidebarNav && (title.startsWith("Delete") || title.equals("Deactivate"));
        button.setFont(font(13, true));
        button.setForeground(primary ? Color.WHITE : destructive ? danger : accent);
        button.setUI(new BasicButtonUI() {
            @Override public void paint(Graphics g, JComponent c) {
                boolean hover = button.getModel().isRollover() || button.getModel().isPressed();
                Color fill = primary ? (hover ? BLUE.darker() : BLUE) : (hover ? soft : surface);
                round(g, c, button.isEnabled() ? fill : border, button.hasFocus() ? accent : border);
                super.paint(g, c);
            }
        });
        button.setContentAreaFilled(false);
        button.setOpaque(false);
        button.setRolloverEnabled(true);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setBorder(BorderFactory.createEmptyBorder(9, 16, 9, 16));
    }

    private void styleTable(JTable table) {
        table.setBackground(surface);
        table.setForeground(ink);
        table.setRowHeight(35);
        table.setFont(font(13, false));
        table.setSelectionBackground(soft);
        table.setSelectionForeground(ink);
        table.setGridColor(border);
        table.setShowVerticalLines(false);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setDefaultRenderer(new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean selected,
                    boolean focused, int row, int col) {
                super.getTableCellRendererComponent(t, v, selected, focused, row, col);
                setBackground(soft);
                setForeground(ink);
                setFont(font(12, true));
                setBorder(BorderFactory.createEmptyBorder(10, 9, 10, 4));
                return this;
            }
        });
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean selected,
                    boolean focused, int row, int col) {
                super.getTableCellRendererComponent(t, v, selected, focused, row, col);
                String text = String.valueOf(v);
                setToolTipText(v == null ? null : text);
                setBorder(BorderFactory.createEmptyBorder(0, 9, 0, 4));
                setForeground(switch (text) {
                    case "ACTIVE", "CLEARED", "ELIGIBLE" -> green;
                    case "INACTIVE", "WITHDRAWN", "PENDING" -> danger;
                    case "ODD", "EVEN", "GRADUATED" -> accent;
                    default -> text.startsWith("BLOCKED") ? danger : ink;
                });
                setBackground(selected ? soft : surface);
                return this;
            }
        });
    }
}
