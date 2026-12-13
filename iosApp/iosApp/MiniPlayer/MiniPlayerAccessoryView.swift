import SwiftUI

private enum MiniPlayerLayout {
    static let height: CGFloat = 65
}

private struct MiniPlayerLoadingBars: View {
    @State private var isAnimating = false

    private let restingScales: [CGFloat] = [0.30, 0.15, 0.40]
    private let activeScales: [CGFloat] = [0.95, 1.00, 0.80]
    private let durations: [Double] = [0.50, 0.65, 0.40]

    var body: some View {
        HStack(alignment: .bottom, spacing: 2.5) {
            ForEach(0..<3, id: \.self) { index in
                Capsule(style: .continuous)
                    .fill(Color.primary)
                    .frame(width: 4, height: 20)
                    .scaleEffect(
                        x: 1,
                        y: isAnimating ? activeScales[index] : restingScales[index],
                        anchor: .bottom
                    )
                    .animation(
                        .easeInOut(duration: durations[index])
                            .repeatForever(autoreverses: true),
                        value: isAnimating
                    )
            }
        }
        .frame(width: 20, height: 20, alignment: .bottom)
        .onAppear { isAnimating = true }
        .accessibilityHidden(true)
    }
}

// Native foreground is required here: tabViewBottomAccessory places SwiftUI
// content above Liquid Glass, while an embedded Compose Metal layer is sampled
// as part of the material backdrop and becomes blurred.
@available(iOS 26.1, *)
struct MiniPlayerAccessoryView: View {
    private enum SwipeDirection {
        case previous
        case next
    }

    let state: MiniPlayerPresentationState
    let onExpand: () -> Void
    let onPlayPause: () -> Void
    let onSkipNext: () -> Void
    let onSkipPrevious: () -> Void

    @State private var carouselOffset: CGFloat = 0
    @State private var optimisticTrack: MiniTrackPresentationState?
    @State private var isTransitioning = false

    var body: some View {
        HStack(spacing: 8) {
            trackCarousel
                .frame(
                    maxWidth: .infinity,
                    minHeight: MiniPlayerLayout.height,
                    maxHeight: MiniPlayerLayout.height
                )

            Button(action: onPlayPause) {
                Group {
                    if state.isBuffering {
                        MiniPlayerLoadingBars()
                    } else {
                        Image(systemName: state.isPlaying ? "pause.fill" : "play.fill")
                            .font(.system(size: 20, weight: .semibold))
                    }
                }
                .frame(width: 36, height: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(state.isBuffering ? "Loading track" : (state.isPlaying ? "Pause" : "Play"))

            Button(action: onSkipNext) {
                Image(systemName: "forward.end.fill")
                    .font(.system(size: 19, weight: .semibold))
                    .frame(width: 36, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Next track")
        }
        .padding(.horizontal, 12)
        .frame(
            maxWidth: .infinity,
            minHeight: MiniPlayerLayout.height,
            maxHeight: MiniPlayerLayout.height
        )
        .accessibilityElement(children: .contain)
        .onChange(of: state.currentTrack?.id) { _, _ in
            optimisticTrack = nil
            isTransitioning = false
        }
    }

    @ViewBuilder
    private var trackCarousel: some View {
        GeometryReader { proxy in
            let width = max(proxy.size.width, 1)
            let currentTrack = optimisticTrack ?? state.currentTrack ?? MiniTrackPresentationState()

            ZStack(alignment: .leading) {
                if let previousTrack = state.previousTrack {
                    trackRow(previousTrack)
                        .offset(x: -width + carouselOffset)
                }

                trackRow(currentTrack)
                    .offset(x: carouselOffset)

                if let nextTrack = state.nextTrack {
                    trackRow(nextTrack)
                        .offset(x: width + carouselOffset)
                }
            }
            .frame(width: width, height: proxy.size.height, alignment: .leading)
            .clipped()
            .contentShape(Rectangle())
            .onTapGesture(perform: onExpand)
            .highPriorityGesture(
                DragGesture(minimumDistance: 12)
                    .onChanged { value in
                        guard !isTransitioning else { return }
                        let horizontal = value.translation.width
                        let vertical = value.translation.height
                        guard abs(horizontal) > abs(vertical) else {
                            carouselOffset = 0
                            return
                        }

                        if horizontal > 0, state.previousTrack == nil {
                            carouselOffset = horizontal * 0.12
                        } else if horizontal < 0, state.nextTrack == nil {
                            carouselOffset = horizontal * 0.12
                        } else {
                            carouselOffset = horizontal
                        }
                    }
                    .onEnded { value in
                        guard !isTransitioning else { return }
                        let horizontal = value.translation.width
                        let vertical = value.translation.height
                        let projected = value.predictedEndTranslation.width
                        let threshold = width * 0.25

                        if abs(horizontal) > abs(vertical), projected < -threshold,
                           let nextTrack = state.nextTrack {
                            completeSwipe(.next, track: nextTrack, width: width)
                        } else if abs(horizontal) > abs(vertical), projected > threshold,
                                  let previousTrack = state.previousTrack {
                            completeSwipe(.previous, track: previousTrack, width: width)
                        } else {
                            withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                                carouselOffset = 0
                            }
                            if abs(vertical) > abs(horizontal), vertical < -36 {
                                onExpand()
                            }
                        }
                    }
            )
        }
    }

    private func trackRow(_ track: MiniTrackPresentationState) -> some View {
        HStack(spacing: 10) {
            CachedArtworkImage(urlString: track.artworkURL)
                .frame(width: 47, height: 47)
                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
                .accessibilityHidden(true)

            VStack(alignment: .leading, spacing: 2) {
                Text(track.title.isEmpty ? "Now Playing" : track.title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)

                if !track.artist.isEmpty {
                    Text(track.artist)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(
            maxWidth: .infinity,
            minHeight: MiniPlayerLayout.height,
            maxHeight: MiniPlayerLayout.height,
            alignment: .leading
        )
    }

    private func completeSwipe(
        _ direction: SwipeDirection,
        track: MiniTrackPresentationState,
        width: CGFloat
    ) {
        isTransitioning = true
        let destination = direction == .next ? -width : width

        withAnimation(.easeOut(duration: 0.18)) {
            carouselOffset = destination
        }

        DispatchQueue.main.asyncAfter(deadline: .now() + 0.18) {
            optimisticTrack = track
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                carouselOffset = 0
            }

            switch direction {
            case .previous:
                onSkipPrevious()
            case .next:
                onSkipNext()
            }

            // Avoid permanently locking the gesture or keeping stale optimistic UI
            // if playback fails to emit a new current item for any reason.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.8) {
                if optimisticTrack?.id == track.id {
                    optimisticTrack = nil
                }
                isTransitioning = false
            }
        }
    }
}
