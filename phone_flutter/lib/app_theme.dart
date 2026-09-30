import 'package:flutter/material.dart';

const ink = Color(0xFF183239);
const muted = Color(0xFF667C80);
const canvas = Color(0xFFF5F7F5);
const sea = Color(0xFF087E78);
const mint = Color(0xFFD9F4EB);
const outline = Color(0xFFE1E9E5);
const lessonColors = <Color>[
  Color(0xFFE4F4EE),
  Color(0xFFECE9FA),
  Color(0xFFFFEEE0),
  Color(0xFFE4EFFA),
  Color(0xFFF8E9EF),
  Color(0xFFEAF2D8),
  Color(0xFFE8EBF8),
  Color(0xFFF5E4F0),
  Color(0xFFE2F1EA),
  Color(0xFFF3F0D9),
  Color(0xFFEEE7F6),
  Color(0xFFE6EAF4),
];
const lessonAccents = <Color>[
  Color(0xFF087E78),
  Color(0xFF7667BD),
  Color(0xFFC77B42),
  Color(0xFF3976B4),
  Color(0xFFAD5979),
  Color(0xFF64833F),
  Color(0xFF5265B0),
  Color(0xFFA5588F),
  Color(0xFF3A917D),
  Color(0xFF9A872B),
  Color(0xFF704BA9),
  Color(0xFF5E6DAB),
];

ThemeData courseTheme() => ThemeData(
  useMaterial3: true,
  colorScheme: ColorScheme.fromSeed(seedColor: sea, surface: canvas),
  scaffoldBackgroundColor: canvas,
  appBarTheme: const AppBarTheme(
    backgroundColor: canvas,
    foregroundColor: ink,
    elevation: 0,
    surfaceTintColor: Colors.transparent,
  ),
  textTheme: const TextTheme(
    headlineLarge: TextStyle(
      fontSize: 31,
      fontWeight: FontWeight.w800,
      letterSpacing: -.8,
      color: ink,
      height: 1.18,
    ),
    headlineMedium: TextStyle(
      fontSize: 24,
      fontWeight: FontWeight.w800,
      color: ink,
      height: 1.2,
    ),
    titleLarge: TextStyle(
      fontSize: 20,
      fontWeight: FontWeight.w700,
      color: ink,
    ),
    titleMedium: TextStyle(
      fontSize: 16,
      fontWeight: FontWeight.w700,
      color: ink,
    ),
    bodyMedium: TextStyle(fontSize: 14, color: ink, height: 1.45),
  ),
  inputDecorationTheme: InputDecorationTheme(
    filled: true,
    fillColor: Colors.white,
    contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 15),
    border: OutlineInputBorder(
      borderRadius: BorderRadius.circular(16),
      borderSide: const BorderSide(color: outline),
    ),
    enabledBorder: OutlineInputBorder(
      borderRadius: BorderRadius.circular(16),
      borderSide: const BorderSide(color: outline),
    ),
  ),
  filledButtonTheme: FilledButtonThemeData(
    style: FilledButton.styleFrom(
      backgroundColor: ink,
      foregroundColor: Colors.white,
      minimumSize: const Size(48, 52),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
    ),
  ),
  cardTheme: CardThemeData(
    color: Colors.white,
    elevation: 0,
    shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(22)),
  ),
);

Widget sectionLabel(String title, {String? trailing}) => Padding(
  padding: const EdgeInsets.only(bottom: 13),
  child: Row(
    children: [
      Text(
        title,
        style: const TextStyle(
          fontSize: 18,
          fontWeight: FontWeight.w800,
          color: ink,
        ),
      ),
      if (trailing != null) ...[
        const Spacer(),
        Text(
          trailing,
          style: const TextStyle(
            fontSize: 12,
            color: muted,
            fontWeight: FontWeight.w600,
          ),
        ),
      ],
    ],
  ),
);

Widget softCard({
  required Widget child,
  EdgeInsets padding = const EdgeInsets.all(18),
  Color color = Colors.white,
}) => Container(
  padding: padding,
  decoration: BoxDecoration(
    color: color,
    borderRadius: BorderRadius.circular(22),
    border: Border.all(color: outline.withValues(alpha: .65)),
  ),
  child: child,
);
