package org.atriasoft.gale.render;

/**
 * Handle of a cached pipeline (device.pipeline(state, label): the first label given wins); compared by identity.
 * It is a GpuObject: it is destroyed with its program.
 */
public interface Pipeline extends GpuObject {
	/**
	 * The state the pipeline was made from.
	 * @return the cache key
	 */
	PipelineState state();

	/**
	 * Number of the pipeline in its device (stable, from 1), for the debug tools.
	 * @return the id
	 */
	int id();
}
