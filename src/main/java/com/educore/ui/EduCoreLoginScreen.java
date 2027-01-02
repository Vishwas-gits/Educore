package com.educore.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.geom.RoundRectangle2D;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.JProgressBar;
import javax.swing.SwingConstants;

public final class EduCoreLoginScreen extends JPanel {
    private static final Color BLUE = new Color(37, 87, 223);
    private static final Color INK = new Color(24, 32, 61);
    private static final Color MUTED = new Color(91, 103, 129);
    private static final Color BORDER = new Color(225, 229, 239);
    private static final Color SOFT = new Color(236, 243, 255);

    private final JTextField username = new JTextField();
    private final JPasswordField password = new JPasswordField();
    private final JLabel message = new JLabel(" ");
    private final JButton login = new JButton("Sign in");
    private final JButton visibility = new JButton("Show");
    private final JProgressBar progress = new JProgressBar();
    private Runnable loginAction;

    public EduCoreLoginScreen() {
        setLayout(new BorderLayout());
        setBackground(new Color(246, 247, 252));
        add(leftPanel(), BorderLayout.WEST);
        add(formPanel(), BorderLayout.CENTER);
        setActionMap();
    }

    public void setLoginAction(Runnable action) {
        loginAction = action;
    }

    public String username() {
        return username.getText();
    }

    public char[] password() {
        return password.getPassword();
    }

    public void clearPassword() {
        password.setText("");
    }

    public void setLoading(boolean loading) {
        login.setEnabled(!loading);
        username.setEnabled(!loading);
        password.setEnabled(!loading);
        visibility.setEnabled(!loading);
        progress.setVisible(loading);
        message.setText(loading ? "Signing in..." : " ");
    }

    public void showError(String text) {
        message.setForeground(new Color(190, 52, 83));
        message.setText(text);
    }

    public void showValidation(String text) {
        showError(text);
        (text.toLowerCase().contains("password") ? password : username).requestFocusInWindow();
    }

    private JPanel leftPanel() {
        JPanel panel = new JPanel() {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(BLUE);
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(new Color(255, 255, 255, 24));
                g.fillOval(-90, getHeight() - 260, 420, 420);
                g.setColor(new Color(255, 255, 255, 18));
                g.fillOval(getWidth() - 230, 80, 360, 360);
                g.setColor(Color.WHITE);
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 30));
                g.drawString("EduCore", 54, 82);
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
                g.drawString("Student management, simplified.", 54, 116);
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 34));
                g.drawString("Welcome back", 54, getHeight() / 2);
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 16));
                g.drawString("Sign in to manage and explore", 54, getHeight() / 2 + 34);
                g.drawString("your student directory.", 54, getHeight() / 2 + 58);
                g.dispose();
            }
        };
        panel.setPreferredSize(new Dimension(360, 600));
        panel.setMinimumSize(new Dimension(300, 0));
        panel.setLayout(new BorderLayout());
        return panel;
    }

    private JPanel formPanel() {
        JPanel outer = new JPanel(new GridBagLayout());
        outer.setBackground(new Color(246, 247, 252));
        JPanel form = new JPanel(new GridBagLayout());
        form.setBackground(Color.WHITE);
        form.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(BORDER),
            BorderFactory.createEmptyBorder(32, 32, 28, 32)));
        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridx = 0;
        c.weightx = 1;
        c.insets = new Insets(4, 0, 4, 0);

        JLabel title = new JLabel("Sign in");
        title.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 28));
        title.setForeground(INK);
        c.gridy = 0;
        form.add(title, c);

        JLabel subtitle = new JLabel("Use your EduCore administrator account");
        subtitle.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        subtitle.setForeground(MUTED);
        c.gridy = 1;
        c.insets = new Insets(0, 0, 18, 0);
        form.add(subtitle, c);

        c.insets = new Insets(4, 0, 4, 0);
        c.gridy = 2;
        form.add(fieldLabel("Username"), c);
        style(username);
        c.gridy = 3;
        form.add(username, c);

        c.gridy = 4;
        c.insets = new Insets(12, 0, 4, 0);
        form.add(fieldLabel("Password"), c);

        JPanel passwordRow = new JPanel(new BorderLayout(8, 0));
        passwordRow.setOpaque(false);
        style(password);
        passwordRow.add(password, BorderLayout.CENTER);
        visibility.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
        visibility.setForeground(BLUE);
        visibility.setPreferredSize(new Dimension(58, 44));
        visibility.setMinimumSize(new Dimension(58, 44));
        visibility.setContentAreaFilled(false);
        visibility.setBorderPainted(false);
        visibility.setFocusPainted(false);
        visibility.addActionListener(event -> togglePassword());
        passwordRow.add(visibility, BorderLayout.EAST);
        c.gridy = 5;
        c.insets = new Insets(4, 0, 4, 0);
        form.add(passwordRow, c);

        login.setBackground(BLUE);
        login.setForeground(Color.WHITE);
        login.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
        login.setOpaque(true);
        login.setBorder(BorderFactory.createEmptyBorder(12, 18, 12, 18));
        login.setMinimumSize(new Dimension(180, 48));
        login.setPreferredSize(new Dimension(220, 48));
        login.setFocusPainted(false);
        login.addActionListener(event -> runLogin());
        c.gridy = 6;
        c.insets = new Insets(16, 0, 6, 0);
        form.add(login, c);

        progress.setIndeterminate(true);
        progress.setVisible(false);
        progress.setBorderPainted(false);
        progress.setForeground(BLUE);
        progress.setPreferredSize(new Dimension(220, 10));
        progress.setMinimumSize(new Dimension(220, 10));
        c.gridy = 7;
        c.insets = new Insets(2, 0, 2, 0);
        form.add(progress, c);

        message.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        message.setHorizontalAlignment(SwingConstants.CENTER);
        message.setForeground(MUTED);
        message.setMinimumSize(new Dimension(220, 18));
        c.gridy = 8;
        c.insets = new Insets(6, 0, 0, 0);
        form.add(message, c);

        GridBagConstraints outerConstraints = new GridBagConstraints();
        outerConstraints.gridx = 0;
        outerConstraints.gridy = 0;
        outerConstraints.insets = new Insets(24, 24, 24, 24);
        outerConstraints.fill = GridBagConstraints.BOTH;
        outerConstraints.weightx = 1;
        outerConstraints.weighty = 1;
        outer.add(form, outerConstraints);
        return outer;
    }

    private JLabel fieldLabel(String text) {
        JLabel label = new JLabel(text);
        label.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        label.setForeground(INK);
        return label;
    }

    private void style(javax.swing.JTextField field) {
        field.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 15));
        field.setForeground(INK);
        field.setCaretColor(BLUE);
        field.setMinimumSize(new Dimension(240, 44));
        field.setPreferredSize(new Dimension(320, 44));
        field.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(BORDER),
            BorderFactory.createEmptyBorder(11, 12, 11, 12)));
    }

    private void togglePassword() {
        boolean show = "Show".equals(visibility.getText());
        password.setEchoChar(show ? (char) 0 : '\u2022');
        visibility.setText(show ? "Hide" : "Show");
    }

    private void runLogin() {
        if (loginAction != null) loginAction.run();
    }

    private void setActionMap() {
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            .put(KeyStroke.getKeyStroke("ENTER"), "login");
        getActionMap().put("login", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                runLogin();
            }
        });
    }
}
