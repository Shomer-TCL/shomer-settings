package com.shomer.settings;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

/** Pure host tests; never contact Android Binder or display hardware. */
public class CoverBrightnessCheckTest {
    private static final Object A=new Object(), B=new Object();
    private static CoverBrightnessCheck.Panel p(int id,int type,int ord,Object tok,Boolean support){
      return new CoverBrightnessCheck.Panel(id,type,ord,tok,support);
    }
    private static final CoverBrightnessCheck.Panel INNER=p(0,1,0,A,null), GOOD=p(7,1,1,B,true);
    private void test(String expected,int count,CoverBrightnessCheck.Panel... panels){
      assertEquals(expected,CoverBrightnessCheck.result(panels,count));
    }
    @Test public void twoSeparateInternalPanelsCanReportSupportOrLackOfIt() {
        test("Panel reports support",2,INNER,GOOD);
        test("Panel reports support",2,GOOD,INNER);
        test("Panel reports no support",2,INNER,p(7,1,1,B,false));
        test("Check unavailable",2,INNER,p(7,1,1,B,null));
    }
    @Test public void ambiguousTopologyNeverClaimsSupport() {
       test("Panel not confirmed",1,INNER,GOOD);
       test("Panel not confirmed",2,INNER);
       test("Panel not confirmed",3,INNER,GOOD,p(8,1,2,new Object(),true));
       test("Panel not confirmed",2,INNER,p(7,2,1,B,true));
       test("Panel not confirmed",2,INNER,p(7,1,-1,B,true));
       test("Panel not confirmed",2,INNER,p(7,1,2,B,true));
       test("Panel not confirmed",2,INNER,p(7,1,1,null,true));
       test("Panel not confirmed",2,INNER,p(7,1,0,B,true));
       test("Panel not confirmed",2,INNER,p(7,1,1,A,true));
       test("Panel not confirmed",2,INNER,p(0,1,1,B,true));
       test("Panel not confirmed",2,GOOD,p(6,1,0,A,true));
       test("Panel not confirmed",2,INNER,(CoverBrightnessCheck.Panel)null);
    }
}
