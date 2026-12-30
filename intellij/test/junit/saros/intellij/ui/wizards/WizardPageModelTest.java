package saros.intellij.ui.wizards;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import saros.intellij.ui.wizards.pages.AbstractWizardPage;

public class WizardPageModelTest {

  private static AbstractWizardPage stubPage(String id, boolean backEnabled, boolean nextEnabled) {
    return new AbstractWizardPage(id, null) {
      @Override
      public boolean isBackButtonEnabled() {
        return backEnabled;
      }

      @Override
      public boolean isNextButtonEnabled() {
        return nextEnabled;
      }

      @Override
      public String getNextButtonTitle() {
        return backEnabled ? "Finish" : "Next";
      }
    };
  }

  @Test
  public void testTwoPageFirstLastRepeatedCycle() {
    Wizard.WizardPageModel model = new Wizard.WizardPageModel();
    assertNull(model.getFirstPage());

    AbstractWizardPage page1 = stubPage("select", false, true);
    AbstractWizardPage page2 = stubPage("files", true, true);
    model.registerPage("select", page1);
    model.registerPage("files", page2);

    assertSame(page1, model.getFirstPage());

    for (int i = 0; i < 3; i++) {
      // Page 1 (FIRST)
      model.setCurrentPagePosition(model.getFirstPage());
      assertSame(page1, model.getCurrentPage());
      assertNull(model.getBackPage());
      assertSame(page2, model.getNextPage());
      assertFalse(page1.isBackButtonEnabled());
      assertTrue(page1.isNextButtonEnabled());
      assertEquals("Next", page1.getNextButtonTitle());

      // Page 2 (LAST)
      model.setCurrentPagePosition(model.getNextPage());
      assertSame(page2, model.getCurrentPage());
      assertSame(page1, model.getBackPage());
      assertNull(model.getNextPage());
      assertTrue(page2.isBackButtonEnabled());
      assertTrue(page2.isNextButtonEnabled());
      assertEquals("Finish", page2.getNextButtonTitle());

      // Return to Page 1 via Back
      model.setCurrentPagePosition(model.getBackPage());
      assertSame(page1, model.getCurrentPage());
      assertNull(model.getBackPage());
      assertSame(page2, model.getNextPage());
      assertTrue(page1.isNextButtonEnabled());
    }
  }
}
