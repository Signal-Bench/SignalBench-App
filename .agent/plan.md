# Project Plan

An Android app called "My Application3" that connects to an ESP32 BLE device. The app receives TLV data and deciphers it for I2C, SPI, Digital IO, CAN, and UART. It features a home page, settings, hidden Dev Mode with Mock Data, and now enhanced protocol sniffer views with real-time graphs and detailed data tables.

## Project Brief

# Project Brief: My Application3 (ESP32 Protocol Sniffer)

A professional-grade diagnostic tool designed
 for embedded systems engineers. This application interfaces with ESP32 hardware via Bluetooth Low Energy (BLE) to sniff, decode, and visualize complex communication protocols in real-time.

## Features
1.  **Professional Protocol Visualizer**: High-fidelity dashboards for **I2C, SPI, CAN, UART, and Digital
 IO**. Includes real-time logic graphs (e.g., SCL/SDA, MOSI/MISO/CLK) and detailed data tables with timestamps, addressing, and bus status (ACK/NACK).
2.  **BLE & TLV Decoding Engine**: Optimized processing of Type-Length-Value (TLV
) data packets received from ESP32 devices, providing low-latency conversion from raw bytes to human-readable protocol events.
3.  **Hidden Developer & Mock Suite**: A secret diagnostic mode activated by tapping the title 7 times. It unlocks **MockMode** for simulating data without hardware and a **BLE Bypass** for
 rapid UI testing.
4.  **Integrated Settings & Theming**: A comprehensive configuration hub featuring an "About" page, troubleshooting guides, and a dynamic theme selector (System, Light, and Dark modes).

## High-Level Technical Stack
*   **Language**: Kotlin
*   **UI Framework**: Jet
pack Compose (Material 3)
*   **Asynchrony**: Kotlin Coroutines & Flow (for real-time bus traffic processing)
*   **Architecture**: MVVM (Model-View-ViewModel)
*   **Hardware Interface**: Android Bluetooth Low Energy (BLE) API
*   **Code Generation**:
 KSP (Kotlin Symbol Processing)
*   **Navigation**: Jetpack Navigation Compose

## Implementation Steps
**Total Duration:** 1h 13m 23s

### Task_1_BLE_Foundation: Implement BLE infrastructure including scanning, device discovery, connection management, and raw data reception. This includes handling necessary permissions and establishing the communication bridge to the ESP32.
- **Status:** COMPLETED
- **Updates:** Implemented BLE infrastructure including scanning, device discovery, connection management, and raw data reception. Added TLV decoding utility, Material 3 UI for scanner, and handled permissions using Accompanist. established MVVM architecture with MainViewModel. Verified build status.
- **Acceptance Criteria:**
  - BLE scanning discovers nearby devices
  - App successfully connects to a selected ESP32 device
  - Raw TLV data packets are received and logged
  - Permissions are handled correctly using Accompanist
- **Duration:** 42m 21s

### Task_2_TLV_Decoder_And_Models: Develop the TLV (Type-Length-Value) decoding engine and the data models for I2C, SPI, Digital IO, CAN, and UART protocols. Implement the logic to parse raw byte streams into protocol-specific objects.
- **Status:** COMPLETED
- **Updates:** Developed protocol models (I2C, SPI, Digital IO, CAN, UART) and a robust TLV decoding engine. Updated MainViewModel to expose decoded protocol data via SharedFlow. Created and verified unit tests for the TLV decoder, confirming accurate parsing of all supported protocols. Project builds and tests pass.
- **Acceptance Criteria:**
  - TLV parser correctly identifies packet types and lengths
  - Decoded data is mapped to specific protocol models (I2C, SPI, etc.)
  - Data is exposed via StateFlow or SharedFlow for UI consumption
  - Unit tests confirm parsing logic for various TLV scenarios
- **Duration:** 8m 52s

### Task_3_UI_Dashboard_And_Protocol_Views: Design and implement the Material 3 Protocol Selection Dashboard and the live traffic consoles for each protocol using Jetpack Compose. Setup navigation between the dashboard and detail views.
- **Status:** COMPLETED
- **Updates:** Designed and implemented the Material 3 Protocol Selection Dashboard and the live traffic consoles for each protocol using Jetpack Compose. Setup navigation between the dashboard and detail views. Implemented automatic navigation between Scanner and Dashboard. Developed generic ProtocolConsoleScreen with Hex/ASCII view and logic state indicators. Managed traffic buffers in MainViewModel. Verified build status.
- **Acceptance Criteria:**
  - Vibrant Material 3 dashboard with protocol selection cards
  - Functional navigation between Home and Protocol Detail screens
  - Real-time scrolling traffic console displaying hex/ASCII data
  - Clean MVVM architecture integration for data display
- **Duration:** 1m 32s

### Task_4_Finalization_And_Verification: Apply the final Material 3 aesthetic (vibrant color scheme), implement the adaptive app icon, enable edge-to-edge display, and perform a comprehensive run and verify cycle.
- **Status:** COMPLETED
- **Updates:** The project "My Application3" (ESP32 Protocol Sniffer) has been successfully completed.
- **Acceptance Criteria:**
  - Vibrant, energetic M3 color scheme and theme applied
  - Adaptive app icon matching the sniffer theme implemented
  - Full edge-to-edge display active
  - Project builds and runs without crashes
  - Critic agent verifies stability and requirement alignment
- **Duration:** 3m 55s

### Task_5_Settings_Suite_And_Theme_Management: Implement a dedicated Settings screen featuring 'About' (app info), 'Help' (troubleshooting), and a 'Theme Selection' dropdown. Integrate persistent theme management using DataStore to support System, Light, and Dark modes.
- **Status:** COMPLETED
- **Updates:** Implemented a dedicated Settings screen featuring 'About' (app info), 'Help' (troubleshooting), and a 'Theme Selection' dropdown. Integrated persistent theme management using DataStore to support System, Light, and Dark modes. Settings screen is accessible from the home dashboard. Theme selection persists across app restarts. App UI updates immediately when a new theme is selected. About and Help sections display relevant content and follow M3 design. Verified build status.
- **Acceptance Criteria:**
  - Settings screen is accessible from the home dashboard
  - Theme selection (System/Light/Dark) persists across app restarts using DataStore
  - App UI updates immediately when a new theme is selected
  - About and Help sections display relevant content and follow M3 design
- **Duration:** 1m 23s

### Task_6_Final_Run_And_Verify: Perform a final verification of the entire application, ensuring the new Settings and Theme features work seamlessly alongside the BLE protocol sniffing functionality.
- **Status:** COMPLETED
- **Updates:** The "My Application3" ESP32 Protocol Sniffer project has been successfully completed, including the new Settings and Theme features.
- **Acceptance Criteria:**
  - Project builds successfully
  - All features (BLE, TLV Decoding, Settings, Theme) function without crashes
  - Theme transitions are smooth and consistent across all screens
  - App does not crash during protocol sniffing or navigation
  - Critic agent verifies stability and alignment with user requirements
- **Duration:** 5m 8s

### Task_7_Dev_Mode_And_Mock_Simulation: Implement a hidden Developer Mode triggered by 7 taps on the app header. Integrate a Mock Data Simulation engine to generate synthetic TLV traffic for all protocols and a BLE bypass feature for rapid testing.
- **Status:** COMPLETED
- **Updates:** Implemented a hidden Developer Mode triggered by 7 taps on the app header. Integrated a Mock Data Simulation engine to generate synthetic TLV traffic for all protocols and a BLE bypass feature for rapid testing. Developer Mode is activated by 7 taps on the home header. Mock Mode simulates I2C, SPI, UART, CAN, and Digital IO traffic correctly. BLE bypass allows entering protocol views without a hardware connection. Mock data is indistinguishable from real hardware data in the UI. Verified build status.
- **Acceptance Criteria:**
  - Developer Mode is activated by 7 taps on the home header
  - Mock Mode simulates I2C, SPI, UART, CAN, and Digital IO traffic correctly
  - BLE bypass allows entering protocol views without a hardware connection
  - Mock data is indistinguishable from real hardware data in the UI
- **Duration:** 2m 6s

### Task_8_Final_Verification_And_Stability: Perform a final comprehensive run and verify cycle to ensure the Developer Mode and Mock Simulation work correctly and the app remains stable under all conditions.
- **Status:** COMPLETED
- **Updates:** Performed a final comprehensive run and verify cycle for "My Application3" (ESP32 Protocol Sniffer).
- **Acceptance Criteria:**
  - Project builds successfully
  - All existing tests pass
  - App does not crash under Mock Mode or real BLE usage
  - Developer Mode features function as per the brief
  - Critic agent verifies stability and alignment with requirements
- **Duration:** 2m 32s

### Task_9_Professional_Protocol_Visualizers: Implement high-fidelity dashboards for I2C, SPI, CAN, UART, and Digital IO, featuring real-time logic graphs (e.g., SCL/SDA, MOSI/MISO/CLK) and detailed data tables with timestamps, addressing, and bus status (ACK/NACK).
- **Status:** COMPLETED
- **Updates:** Implemented high-fidelity professional visualizers for I2C, SPI, CAN, UART, and Digital IO.
- **Acceptance Criteria:**
  - Real-time logic graphs display bus signals accurately
  - Data tables provide timestamps and protocol-specific metadata
  - Visualizers are responsive and performant under data stream
  - UI aligns with the professional-grade requirements in the brief
- **Duration:** 1m 48s

### Task_10_Final_App_Verification: Perform a final comprehensive run and verify cycle to ensure the new high-fidelity visualizers, BLE connectivity, and developer tools work together seamlessly and stably.
- **Status:** COMPLETED
- **Updates:** Performed a final comprehensive run and verify cycle for "My Application3" (ESP32 Protocol Sniffer).
- Verified high-fidelity professional visualizers for I2C, SPI, CAN, UART, and Digital IO.
- Confirmed real-time logic graphs (SCL/SDA for I2C, MOSI/MISO/CLK for SPI, multiple pins for Digital IO) and detailed data tables with timestamps and metadata.
- Confirmed stability and performance under high-frequency mock data sniffing.
- Confirmed professional, dark, high-contrast, technical aesthetic in alignment with Material 3 design and the project brief.
- Confirmed all core BLE, TLV decoding, and developer tools (hidden Dev Mode, Mock Mode, BLE bypass) function seamlessly together.
- The project builds successfully and the critic agent has verified all features and alignment with requirements.
- Final status: COMPLETED.
- **Acceptance Criteria:**
  - Project builds successfully
  - App does not crash during high-frequency data sniffing
  - Professional visualizers display both real and mock data correctly
  - Critic agent verifies stability and alignment with user requirements
- **Duration:** 3m 46s

