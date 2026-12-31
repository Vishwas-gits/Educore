package com.educore;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

public class Main {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(Main::open);
    }

    private static void open() {
        JFrame frame = new JFrame("EduCore | Day 1 connection test");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        JPanel panel = new JPanel(new BorderLayout(12,18));
        panel.setBorder(BorderFactory.createEmptyBorder(24,24,24,24));
        JTextField number = new JTextField("CSE001", 18);
        JButton search = new JButton("Find student");
        JLabel result = new JLabel("Enter a register number to query Oracle.");
        JPanel form = new JPanel();
        form.add(new JLabel("Register number"));
        form.add(number);
        form.add(search);
        panel.add(form, BorderLayout.NORTH);
        panel.add(result, BorderLayout.CENTER);
        search.addActionListener(event -> {
            String key = number.getText().strip().toUpperCase(Locale.ROOT);
            if (key.isEmpty()) {
                result.setText("Register number is required.");
                return;
            }
            search.setEnabled(false);
            result.setText("Checking Oracle...");
            new SwingWorker<String, Void>() {
                protected String doInBackground() throws Exception {
                    return StudentDao.lookup(key);
                }
                protected void done() {
                    search.setEnabled(true);
                    try {
                        result.setText(get());
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        result.setText("Search interrupted.");
                    } catch (ExecutionException ex) {
                        Throwable cause = ex.getCause();
                        if (cause instanceof java.sql.SQLException sql)
                            System.err.println("Oracle error code " + sql.getErrorCode());
                        result.setText(cause instanceof IllegalStateException ? cause.getMessage()
                            : "Lookup failed. Check Oracle connection and schema.");
                    }
                }
            }.execute();
        });
        frame.setContentPane(panel);
        frame.getRootPane().setDefaultButton(search);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }
}
