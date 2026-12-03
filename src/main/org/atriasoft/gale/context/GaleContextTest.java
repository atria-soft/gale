package org.atriasoft.gale.context;

import org.atriasoft.gale.GaleApplication;

class GaleApplicationTest extends GaleApplication {
	
}

public class GaleContextTest extends GaleContext {
	
	public GaleContextTest() {
		super(new GaleApplicationTest(), new String[0]);
		setContext(this);
	}
	
	/** No OpenGL context in a test: nothing to flush. */
	@Override
	protected void flushFacade() {
	}
	
	@Override
	public int run() {
		// TODO Auto-generated method stub
		return 0;
	}
	
}
