/**
 * The XSpec runner, with no dependency on Maven. The Maven plugin and the command run whole test folders through
 * {@link io.github.hutchkintoot.xspec.runner.XSpecSession} with a
 * {@link io.github.hutchkintoot.xspec.runner.RunRequest}.
 * <p>
 * Code outside this project, such as the XSpec language server (xspec-tools), checks and runs single files with
 * these types. They are kept compatible between minor releases, and a change to them is noted in the release
 * notes:
 * <ul>
 * <li>{@link io.github.hutchkintoot.xspec.runner.XSpecDistribution}: unpacks a bundled XSpec
 * ({@code unpack(URL, String, Path)}) or uses one in place ({@code existing});</li>
 * <li>{@link io.github.hutchkintoot.xspec.runner.SaxonEnvironment}: the processor, catalogs and initializer;</li>
 * <li>{@link io.github.hutchkintoot.xspec.runner.XSpecRunner} with its {@code Options}: {@code check} compiles a
 * file without running it, {@code run} runs it, and {@code Options} can carry an
 * {@link io.github.hutchkintoot.xspec.runner.XSpecRunner.ScenarioAt} to run one scenario;</li>
 * <li>{@link io.github.hutchkintoot.xspec.runner.XSpecTest}, {@link io.github.hutchkintoot.xspec.runner.TestResult}
 * and {@link io.github.hutchkintoot.xspec.runner.Problem}: the file to run, and what came of it;</li>
 * <li>{@link io.github.hutchkintoot.xspec.runner.SourceMap}: where each scenario and expectation is written.</li>
 * </ul>
 * Everything else is public only for the plugin and the command, and can change in any release.
 */
package io.github.hutchkintoot.xspec.runner;
